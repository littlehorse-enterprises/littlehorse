import {
  Edge as EdgeProto,
  LHStatus,
  NodeRun,
  TaskNode,
  ThreadSpec,
  VariableAssignment,
  VariableValue,
} from 'littlehorse-client/proto'
import { decorateRunEdge, edgeScope } from './decorateRunEdge'
import { extractEdges } from './extractEdges'

const GROUP = 'handler:5-fail-task-TASK:0'

/** `1-value-TASK` → `2-nop-NOP`, which branches to `3-yes` when the task returned `expected`, else `4-no`. */
const branchingThread = (expected: string): ThreadSpec =>
  ThreadSpec.create({
    nodes: {
      '1-value-TASK': {
        node: { oneofKind: 'task', task: TaskNode.create() },
        outgoingEdges: [{ sinkNodeName: '2-nop-NOP' }],
      },
      '2-nop-NOP': {
        node: { oneofKind: 'nop', nop: {} },
        outgoingEdges: [
          EdgeProto.create({
            sinkNodeName: '3-yes',
            edgeCondition: {
              oneofKind: 'legacyCondition',
              legacyCondition: {
                left: VariableAssignment.create({
                  source: { oneofKind: 'nodeOutput', nodeOutput: { nodeName: '1-value-TASK' } },
                }),
                comparator: 0,
                right: VariableAssignment.create({
                  source: { oneofKind: 'literalValue', literalValue: { value: { oneofKind: 'str', str: expected } } },
                }),
              },
            },
          }),
          EdgeProto.create({ sinkNodeName: '4-no' }),
        ],
      },
    },
  })

const visits = (threadRunNumber: number, ...names: string[]) =>
  names.map((nodeName, position) => NodeRun.create({ id: { threadRunNumber, position }, nodeName }))
const outputs = (value: string): Record<string, VariableValue> => ({
  '1-value-TASK': { value: { oneofKind: 'str', str: value } },
})

const parentSpec = branchingThread('A')
const handlerSpec = branchingThread('B')
const parentRun = { nodeRuns: visits(0, '1-value-TASK', '2-nop-NOP', '4-no'), nodeOutputValues: outputs('A') }
const handlerRun = { nodeRuns: visits(1, '1-value-TASK', '2-nop-NOP', '3-yes'), nodeOutputValues: outputs('B') }
const scopes = new Map([
  [undefined, edgeScope(parentSpec, '', parentRun)],
  [GROUP, edgeScope(handlerSpec, `${GROUP}/`, handlerRun)],
])
const handled = { number: 1, status: LHStatus.COMPLETED, failureName: 'boom', failureMessage: '' }

const decorate = (edges: ReturnType<typeof extractEdges>) =>
  edges.map(edge =>
    decorateRunEdge(
      edge,
      groupId => scopes.get(groupId),
      () => handled
    )
  )
const branches = (edges: ReturnType<typeof extractEdges>) =>
  decorate(edges)
    .filter(edge => edge.data?.isConditionalBranchEdge)
    .map(edge => ({
      target: edge.target,
      animated: edge.animated,
      fade: edge.data?.fade,
      outputs: edge.data?.nodeOutputValues,
    }))

/** The handler's edges as extractExceptionHandlers inlines them. */
const inlined = (spec: ThreadSpec) =>
  extractEdges(spec).map(edge => ({
    ...edge,
    source: `${GROUP}/${edge.source}`,
    target: `${GROUP}/${edge.target}`,
    data: { ...edge.data!, handlerGroupId: GROUP },
  }))

test("an inlined handler's branches read the handler ThreadRun, not the open thread's same-named nodes", () => {
  expect(branches(inlined(handlerSpec))).toEqual([
    { target: `${GROUP}/3-yes`, animated: true, fade: false, outputs: outputs('B') },
    { target: `${GROUP}/4-no`, animated: false, fade: true, outputs: outputs('B') },
  ])
})

test("the open thread's branches still read its own ThreadRun", () => {
  expect(branches(extractEdges(parentSpec))).toEqual([
    { target: '3-yes', animated: false, fade: true, outputs: outputs('A') },
    { target: '4-no', animated: true, fade: false, outputs: outputs('A') },
  ])
})

test('only the resume edge from the exit the handler reached is highlighted', () => {
  const parent = edgeScope(parentSpec, '', {
    nodeRuns: [
      NodeRun.create({ nodeName: 'throwing', id: { position: 0 }, failures: [{ failureHandlerThreadrunId: 1 }] }),
      NodeRun.create({ nodeName: '6-complete-EXIT', id: { position: 1 } }),
    ],
  })
  const resume = (exit: string) => ({
    id: `${GROUP}/resume-${exit}`,
    source: `${GROUP}/${exit}`,
    target: '6-complete-EXIT',
    data: {
      ...EdgeProto.create({ sinkNodeName: '6-complete-EXIT' }),
      isResumeEdge: true,
      handlerGroupId: GROUP,
      resumeFromNodeId: exit,
      resumeSourceNodeId: 'throwing',
    },
  })
  const fades = (run?: typeof handled) =>
    [resume('3-yes'), resume('4-no')].map(
      edge =>
        decorateRunEdge(
          edge,
          groupId => (groupId ? scopes.get(groupId) : parent),
          () => run
        ).data?.fade
    )

  expect(fades(handled)).toEqual([false, true])
  expect(fades({ ...handled, status: LHStatus.RUNNING })).toEqual([true, true])
  expect(fades(undefined)).toEqual([true, true])
})

test.each([undefined, 'outer'])(
  'resume targets use the matching parent visit, including nested handlers (%s)',
  parentGroup => {
    const parent = edgeScope(parentSpec, parentGroup ? `${parentGroup}/` : '', {
      nodeRuns: [
        NodeRun.create({ nodeName: 'throwing', id: { position: 0 }, failures: [{ failureHandlerThreadrunId: 1 }] }),
        NodeRun.create({ nodeName: 'old-target', id: { position: 1 } }),
        NodeRun.create({ nodeName: 'throwing', id: { position: 10 }, failures: [{ failureHandlerThreadrunId: 2 }] }),
        NodeRun.create({ nodeName: 'new-target', id: { position: 11 } }),
      ],
    })
    const handler = edgeScope(handlerSpec, `${GROUP}/`, { nodeRuns: visits(2, 'exit') })
    const fade = (target: string, number = 2) =>
      decorateRunEdge(
        {
          id: target,
          source: `${GROUP}/exit`,
          target: `${parent.prefix}${target}`,
          data: {
            ...EdgeProto.create(),
            isResumeEdge: true,
            handlerGroupId: GROUP,
            resumeFromNodeId: 'exit',
            resumeSourceNodeId: 'throwing',
            resumeParentGroupId: parentGroup,
          },
        },
        id => (id === GROUP ? handler : id === parentGroup ? parent : undefined),
        () => ({ ...handled, number })
      ).data?.fade
    expect(fade('old-target')).toBe(true)
    expect(fade('new-target')).toBe(false)
    expect(fade('new-target', 99)).toBe(true)
    parent.nodeRuns = parent.nodeRuns?.filter(n => n.id?.position !== 11)
    expect(fade('new-target')).toBe(true)
  }
)
