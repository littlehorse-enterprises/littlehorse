/** @jest-environment node */
import { lhClient } from '@/app/lhClient'
import {
  InlineWfSpec,
  LHStatus,
  NodeRun,
  TaskRun,
  TaskRunId,
  ThreadRun,
  VariableAssignment,
  WfRun,
  WfSpec,
} from 'littlehorse-client/proto'
import { ClientError, Status } from 'nice-grpc-common'
import { getWfRun } from './getWfRun'
import { searchWfRun } from '../(authenticated)/[tenantId]/(diagram)/wfSpec/[...props]/actions/searchWfRun'

jest.mock('@/app/lhClient', () => ({ lhClient: jest.fn() }))
jest.mock('./getInheritedVariables', () => ({
  getInheritedVariables: jest.fn().mockResolvedValue({ variables: [], tooLarge: false }),
}))

const wfRunId = { id: 'run' }
const props = { wfRunId, tenantId: 'tenant' }
const client = {
  getInactiveThreadRun: jest.fn(),
  getWfRun: jest.fn(),
  getWfSpec: jest.fn(),
  getInlineWfSpec: jest.fn(),
  listNodeRuns: jest.fn(),
  listVariables: jest.fn(),
  getTaskRun: jest.fn<Promise<TaskRun>, [TaskRunId]>(),
  searchWfRun: jest.fn(),
}

const taskRun = (id: TaskRunId): TaskRun =>
  TaskRun.create({
    id,
    attempts: [{ result: { oneofKind: 'output', output: { value: { oneofKind: 'str', str: id.taskGuid } } } }],
  })

const configureWorkflow = (referencedNames: string[], allNames = referencedNames) => {
  client.getWfRun.mockResolvedValue(
    WfRun.create({
      id: wfRunId,
      wfSpecSource: { oneofKind: 'wfSpecId', wfSpecId: { name: 'spec', majorVersion: 0, revision: 0 } },
      threadRuns: [ThreadRun.create({ number: 0, threadSpecName: 'main' })],
    })
  )
  client.getWfSpec.mockResolvedValue(
    WfSpec.create({
      entrypointThreadName: 'main',
      threadSpecs: {
        main: {
          nodes: {
            branch: {
              outgoingEdges: referencedNames.map(nodeName => ({
                edgeCondition: {
                  oneofKind: 'condition',
                  condition: VariableAssignment.create({
                    source: { oneofKind: 'nodeOutput', nodeOutput: { nodeName } },
                  }),
                },
              })),
            },
          },
        },
      },
    })
  )
  const nodeRuns = allNames.map((nodeName, position) =>
    NodeRun.create({
      id: { wfRunId, threadRunNumber: 0, position },
      nodeName,
      threadSpecName: 'main',
      nodeType: { oneofKind: 'task', task: { taskRunId: { wfRunId, taskGuid: nodeName } } },
    })
  )
  client.listNodeRuns.mockResolvedValue({ results: nodeRuns })
  return nodeRuns
}

beforeEach(() => {
  jest.clearAllMocks()
  jest.mocked(lhClient).mockResolvedValue(client as unknown as Awaited<ReturnType<typeof lhClient>>)
  client.listVariables.mockResolvedValue({ results: [] })
  client.getTaskRun.mockImplementation(async id => taskRun(id))
  client.searchWfRun.mockResolvedValue({ results: [wfRunId] })
  configureWorkflow(['first', 'second'], ['first', 'second', 'unused'])
})

afterEach(() => jest.restoreAllMocks())

it('resolves archived deep links with their node runs', async () => {
  const archived = ThreadRun.create({ number: 17, threadSpecName: 'main' })
  client.getInactiveThreadRun.mockResolvedValue({ threadRun: archived, inactiveReason: { oneofKind: 'archived' } })
  const node = NodeRun.create({ id: { wfRunId, threadRunNumber: 17, position: 0 }, threadSpecName: 'main' })
  client.listNodeRuns.mockResolvedValue({ results: [node] })
  const result = await getWfRun({ ...props, threadRunNumber: 17 })
  expect(result.wfRun.threadRuns.find(run => run.number === 17)).toMatchObject({ isArchived: true, nodeRuns: [node] })
})

it('loads an archived failure handler that a failed NodeRun names, so the diagram can draw it', async () => {
  const spec = await client.getWfSpec()
  spec.threadSpecs.main.nodes.branch.failureHandlers = [
    { handlerSpecName: 'handler', failureToCatch: { oneofKind: undefined } },
  ]
  const handler = ThreadRun.create({ number: 1, threadSpecName: 'handler', status: LHStatus.COMPLETED })
  client.getInactiveThreadRun.mockResolvedValue({ threadRun: handler, inactiveReason: { oneofKind: 'archived' } })
  const failed = NodeRun.create({
    id: { wfRunId, threadRunNumber: 0, position: 1 },
    threadSpecName: 'main',
    nodeName: 'branch',
    failures: [{ failureName: 'boom', failureHandlerThreadrunId: 1 }],
  })
  const handlerNode = NodeRun.create({ id: { wfRunId, threadRunNumber: 1, position: 0 }, threadSpecName: 'handler' })
  client.listNodeRuns.mockResolvedValue({ results: [failed, handlerNode] })

  const result = await getWfRun(props)

  expect(client.getInactiveThreadRun).toHaveBeenCalledTimes(1)
  expect(client.getInactiveThreadRun).toHaveBeenCalledWith({ wfRunId, threadRunNumber: 1 })
  expect(result.wfRun.threadRuns.find(run => run.number === 1)).toMatchObject({
    isArchived: true,
    status: LHStatus.COMPLETED,
    nodeRuns: [handlerNode],
  })
})

it('does not look up handlers the WfRun still holds', async () => {
  client.getWfRun.mockResolvedValue(
    WfRun.create({
      id: wfRunId,
      wfSpecSource: { oneofKind: 'wfSpecId', wfSpecId: { name: 'spec', majorVersion: 0, revision: 0 } },
      threadRuns: [0, 1].map(number => ThreadRun.create({ number, threadSpecName: 'main' })),
    })
  )
  client.listNodeRuns.mockResolvedValue({
    results: [NodeRun.create({ failures: [{ failureName: 'boom', failureHandlerThreadrunId: 1 }] })],
  })
  await getWfRun(props)
  expect(client.getInactiveThreadRun).not.toHaveBeenCalled()
})

it('does not expose queued runs as selectable diagram runs', async () => {
  client.getInactiveThreadRun.mockResolvedValue({
    threadRun: ThreadRun.create({ number: 17, threadSpecName: 'main' }),
    inactiveReason: { oneofKind: 'queued' },
  })
  const result = await getWfRun({ ...props, threadRunNumber: 17 })
  expect(result.wfRun.threadRuns.map(run => run.number)).toEqual([0])
})

it('loads inline workflows with paginated node runs and condition outputs', async () => {
  const nodeRuns = configureWorkflow(['first', 'second'])
  const wfSpec = await client.getWfSpec()
  client.getWfSpec.mockClear()
  client.getWfRun.mockResolvedValue(
    WfRun.create({
      id: wfRunId,
      wfSpecSource: { oneofKind: 'isInline', isInline: true },
      threadRuns: [ThreadRun.create({ number: 0, threadSpecName: 'main' })],
    })
  )
  client.getInlineWfSpec.mockResolvedValue(
    InlineWfSpec.create({
      entrypointThreadName: wfSpec.entrypointThreadName,
      threadSpecs: wfSpec.threadSpecs,
    })
  )
  const bookmark = new Uint8Array([1])
  client.listNodeRuns
    .mockResolvedValueOnce({ results: [nodeRuns[0]], bookmark })
    .mockResolvedValueOnce({ results: [nodeRuns[1]] })

  const result = await getWfRun(props)

  expect(client.getInlineWfSpec).toHaveBeenCalledWith(wfRunId)
  expect(client.getWfSpec).not.toHaveBeenCalled()
  expect(client.listNodeRuns).toHaveBeenLastCalledWith({ wfRunId, bookmark })
  expect(result.wfRun.threadRuns[0].nodeRuns).toEqual(nodeRuns)
  expect(Object.keys(result.wfRun.threadRuns[0].nodeOutputValues!)).toEqual(['first', 'second'])
})

it.each([Status.NOT_FOUND, Status.UNAVAILABLE, Status.RESOURCE_EXHAUSTED])(
  'preserves the workflow and other outputs when a task fetch fails with status %s',
  async status => {
    const error = new ClientError('/GetTaskRun', status, 'Task output unavailable')
    const log = jest.spyOn(console, 'error').mockImplementation(() => {})
    client.getTaskRun.mockImplementation(async id => {
      if (id.taskGuid === 'first') throw error
      return taskRun(id)
    })

    const result = await getWfRun(props)
    expect(result.wfRun.id).toEqual(wfRunId)
    expect(result.wfRun.threadRuns[0].nodeRuns).toHaveLength(3)
    expect(result.wfRun.threadRuns[0].nodeOutputValues).toEqual({
      second: { value: { oneofKind: 'str', str: 'second' } },
    })
    expect(log).toHaveBeenCalledWith('Error getting task output for diagram', { wfRunId, taskGuid: 'first' }, error)
  }
)

it('fetches only outputs referenced by conditions', async () => {
  const result = await getWfRun(props)
  expect(client.getTaskRun.mock.calls.map(([id]) => id.taskGuid)).toEqual(['first', 'second'])
  expect(Object.keys(result.wfRun.threadRuns[0].nodeOutputValues!)).toEqual(['first', 'second'])
})

it('makes no task requests for a workflow without output conditions', async () => {
  configureWorkflow([], ['unused'])
  await getWfRun(props)
  expect(client.getTaskRun).not.toHaveBeenCalled()
})

it('reads every node-run page before selecting the latest loop output', async () => {
  const [first] = configureWorkflow(['loop'])
  const last = NodeRun.create({
    ...first,
    id: { wfRunId, threadRunNumber: 0, position: 200 },
    nodeType: { oneofKind: 'task', task: { taskRunId: { wfRunId, taskGuid: 'last-loop' } } },
  })
  const bookmark = new Uint8Array([1, 2, 3])
  client.listNodeRuns
    .mockResolvedValueOnce({ results: [first], bookmark })
    .mockResolvedValueOnce({ results: [last], bookmark: new Uint8Array() })

  const result = await getWfRun(props)
  expect(client.listNodeRuns).toHaveBeenCalledTimes(2)
  expect(client.listNodeRuns).toHaveBeenLastCalledWith({ wfRunId, bookmark })
  expect(client.getTaskRun.mock.calls.map(([id]) => id.taskGuid)).toEqual(['last-loop'])
  expect(result.wfRun.threadRuns[0].nodeRuns).toHaveLength(2)
  expect(result.wfRun.threadRuns[0].nodeOutputValues).toEqual({
    loop: { value: { oneofKind: 'str', str: 'last-loop' } },
  })
})

it('skips task outputs for run-list searches even when conditions reference them', async () => {
  const result = await searchWfRun({
    tenantId: 'tenant',
    bookmarkAsString: undefined,
    wfSpecName: 'spec',
    variableFilters: [],
  })
  expect(result.results).toHaveLength(1)
  expect(result.results[0].wfRun.id).toEqual(wfRunId)
  expect(client.getTaskRun).not.toHaveBeenCalled()
})

it('still propagates failures fetching the workflow itself', async () => {
  const error = new ClientError('/GetWfRun', Status.NOT_FOUND, 'Workflow not found')
  client.getWfRun.mockRejectedValue(error)
  await expect(getWfRun(props)).rejects.toBe(error)
  expect(client.getTaskRun).not.toHaveBeenCalled()
})

it('bounds concurrent task fetches and processes every referenced output', async () => {
  configureWorkflow(Array.from({ length: 23 }, (_, index) => `task-${index}`))
  let inFlight = 0
  let maxInFlight = 0
  client.getTaskRun.mockImplementation(async id => {
    inFlight++
    maxInFlight = Math.max(maxInFlight, inFlight)
    await new Promise<void>(resolve => setImmediate(resolve))
    inFlight--
    return taskRun(id)
  })

  const result = await getWfRun(props)
  expect(maxInFlight).toBeGreaterThan(1)
  expect(maxInFlight).toBeLessThanOrEqual(10)
  expect(client.getTaskRun).toHaveBeenCalledTimes(23)
  expect(Object.keys(result.wfRun.threadRuns[0].nodeOutputValues!)).toHaveLength(23)
})

it('skips archived handler hydration in lists while keeping only the latest attempt in detail views', async () => {
  const spec = await client.getWfSpec()
  spec.threadSpecs.main.nodes.branch.failureHandlers = [
    { handlerSpecName: 'handler', failureToCatch: { oneofKind: undefined } },
  ]
  client.listNodeRuns.mockResolvedValue({
    results: Array.from({ length: 23 }, (_, index) =>
      NodeRun.create({
        id: { wfRunId, threadRunNumber: 0, position: index },
        nodeName: 'branch',
        failures: [{ failureHandlerThreadrunId: index + 1 }],
      })
    ),
  })
  await searchWfRun({ tenantId: 'tenant', bookmarkAsString: undefined, wfSpecName: 'spec', variableFilters: [] })
  expect(client.getInactiveThreadRun).not.toHaveBeenCalled()
  await getWfRun(props)
  expect(client.getInactiveThreadRun).toHaveBeenCalledTimes(1)
  expect(client.getInactiveThreadRun).toHaveBeenCalledWith({ wfRunId, threadRunNumber: 23 })
})

it('still hydrates an explicit archived thread when automatic handler hydration is disabled', async () => {
  await getWfRun({ ...props, includeHandlerRuns: false, threadRunNumber: 17 })
  expect(client.getInactiveThreadRun).toHaveBeenCalledWith({ wfRunId, threadRunNumber: 17 })
})

it('hydrates the latest attempt per matching handler, then its nested handlers, only in the selected thread', async () => {
  const spec = WfSpec.create({
    entrypointThreadName: 'main',
    threadSpecs: {
      main: {
        nodes: {
          branch: {
            failureHandlers: [
              {
                handlerSpecName: 'recover',
                failureToCatch: { oneofKind: 'specificFailure', specificFailure: 'TIMEOUT' },
              },
              { handlerSpecName: 'other' },
            ],
          },
        },
      },
      recover: { nodes: { nested: { failureHandlers: [{ handlerSpecName: 'leaf' }] } } },
      other: { nodes: {} },
      leaf: { nodes: {} },
    },
  })
  client.getWfSpec.mockResolvedValue(spec)
  const failed = (
    threadRunNumber: number,
    position: number,
    nodeName: string,
    handler: number,
    failureName = 'TIMEOUT'
  ) =>
    NodeRun.create({
      id: { wfRunId, threadRunNumber, position },
      nodeName,
      failures: [{ failureName, failureHandlerThreadrunId: handler }],
    })
  client.listNodeRuns.mockResolvedValue({
    results: [
      ...Array.from({ length: 1000 }, (_, i) => failed(0, i, 'branch', i + 1)),
      failed(0, 1001, 'branch', 1002, 'CUSTOM'),
      failed(1000, 0, 'nested', 1003),
      failed(9000, 0, 'branch', 9001),
    ],
  })
  client.getInactiveThreadRun.mockImplementation(async ({ threadRunNumber }) => ({
    inactiveReason: { oneofKind: 'archived' },
    threadRun: ThreadRun.create({
      number: threadRunNumber,
      threadSpecName: threadRunNumber === 1000 ? 'recover' : threadRunNumber === 1002 ? 'other' : 'leaf',
    }),
  }))
  await getWfRun({ ...props, threadRunNumber: 0 })
  expect(client.getInactiveThreadRun.mock.calls.map(([id]) => id.threadRunNumber)).toEqual([1000, 1002, 1003])
})
