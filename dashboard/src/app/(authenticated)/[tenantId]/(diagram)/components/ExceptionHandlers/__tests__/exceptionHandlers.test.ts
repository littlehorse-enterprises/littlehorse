import { WorkflowDefinition } from '@/types'
import {
  FailureHandlerDef,
  FailureHandlerDef_LHFailureType,
  LHStatus,
  NodeRun,
  ThreadRun,
  WfSpec,
} from 'littlehorse-client/proto'
import { readFileSync } from 'fs'
import { join } from 'path'
import { extractEdges } from '../../EdgeTypes/extractEdges'
import { handlerFrames, layoutDiagram } from '../../graphLayout'
import { extractNodes } from '../../NodeTypes/extractNodes'
import {
  chipFootprint,
  handlerDimensionsKey,
  extractExceptionHandlers,
  findHandlerRuns,
  handlerCatches,
  HANDLER_LABEL_BAND,
  HANDLER_PADDING,
  NODE_CAPTION_HEIGHT,
  handlerLabelWidth,
  listHandlerGroups,
  rootSourceNodeId,
  type ExceptionHandlerData,
  type HandlerView,
} from '../exceptionHandlers'

// The WfSpec registered by examples/java/exception-handler.
const loadSpec = (): WorkflowDefinition =>
  WfSpec.fromJsonString(readFileSync(join(__dirname, 'example-exception-handler.json'), 'utf-8'), {
    ignoreUnknownFields: true,
  })

const GROUP = 'handler:1-fail-TASK:0'

it('preserves a deep acyclic chain and represents only a real cycle as a terminal chip', () => {
  const spec = WfSpec.create({ entrypointThreadName: 't0' })
  for (let i = 0; i < 7; i++)
    spec.threadSpecs[`t${i}`] = WfSpec.create({
      threadSpecs: {
        x: {
          nodes: {
            entry: { node: { oneofKind: 'entrypoint', entrypoint: {} } },
            task: {
              node: { oneofKind: 'nop', nop: {} },
              failureHandlers: i < 6 ? [{ handlerSpecName: `t${i + 1}` }] : [],
            },
          },
        },
      },
    }).threadSpecs.x
  expect(listHandlerGroups(spec, 't0').map(group => group.handlerSpecName)).toEqual([
    't1',
    't2',
    't3',
    't4',
    't5',
    't6',
  ])
  spec.threadSpecs.t6.nodes.task.failureHandlers = [FailureHandlerDef.create({ handlerSpecName: 't2' })]
  const graph = extractExceptionHandlers(spec, 't0', { isExpanded: () => true })
  const cycles = graph.nodes.filter(node => node.data.cycle)
  expect(cycles).toHaveLength(1)
  expect(cycles[0]).toMatchObject({ type: 'exceptionHandlerChip', data: { handlerSpecName: 't2' } })
  expect(listHandlerGroups(spec, 't0')).toHaveLength(7)
})
const HANDLER = 'exn-handler-1-fail-TASK-FAILURE_TYPE_ERROR'
const handled = { number: 1, status: LHStatus.COMPLETED, failureName: 'TASK_FAILURE', failureMessage: 'Yikes' }

/** Gives the handler a second, failing exit, as a handler that rethrows has. */
const withRethrowingHandler = (spec: WorkflowDefinition): WorkflowDefinition => {
  const handler = WfSpec.clone(spec as WfSpec).threadSpecs[HANDLER]
  const exit = handler.nodes['2-exit-EXIT']
  exit.node = {
    oneofKind: 'exit',
    exit: { result: { oneofKind: 'failureDef', failureDef: { failureName: 'oops', message: 'rethrown' } } },
  }
  return { ...spec, threadSpecs: { ...spec.threadSpecs, [HANDLER]: handler } }
}

describe('extractExceptionHandlers', () => {
  test('an expanded handler holds its own entry, nodes and exit', () => {
    const { nodes, edges } = extractExceptionHandlers(loadSpec(), 'entrypoint', { isExpanded: () => true })

    expect(nodes.map(node => [node.id, node.type])).toEqual([
      [GROUP, 'exceptionHandler'],
      [`${GROUP}/0-entrypoint-ENTRYPOINT`, 'entrypoint'],
      [`${GROUP}/1-my-task-TASK`, 'task'],
      [`${GROUP}/2-exit-EXIT`, 'exit'],
    ])
    expect(nodes.slice(1).every(node => node.data.groupId === GROUP)).toBe(true)

    const throwEdge = edges.find(edge => edge.data?.isExceptionEdge)
    expect(throwEdge).toMatchObject({
      source: '1-fail-TASK',
      sourceHandle: 'source-failure',
      target: `${GROUP}/0-entrypoint-ENTRYPOINT`,
      targetHandle: 'target-0',
    })
    // The handler's exit resumes where the failing task would have gone next.
    expect(
      edges.filter(edge => edge.data?.isResumeEdge).map(edge => [edge.source, edge.target, edge.data?.resumeFromNodeId])
    ).toEqual([[`${GROUP}/2-exit-EXIT`, '2-my-task-TASK', '2-exit-EXIT']])
    expect(edges.filter(edge => !edge.data?.isExceptionEdge && !edge.data?.isResumeEdge).map(e => e.target)).toEqual([
      `${GROUP}/1-my-task-TASK`,
      `${GROUP}/2-exit-EXIT`,
    ])
    // Its own edges say which group they belong to, so they are decorated from the handler's ThreadRun.
    expect(edges.every(edge => edge.data?.handlerGroupId === GROUP)).toBe(true)
  })

  test('a rethrowing handler shows its failing exit and never resumes', () => {
    const { nodes, edges } = extractExceptionHandlers(withRethrowingHandler(loadSpec()), 'entrypoint', {
      isExpanded: () => true,
    })
    expect(nodes.map(node => node.id)).toContain(`${GROUP}/2-exit-EXIT`)
    expect(edges.some(edge => edge.data?.isResumeEdge)).toBe(false)
    expect((nodes[0].data as ExceptionHandlerData).rethrows).toBe(true)
  })

  test.each([undefined, handled])('a visible handler starts as a chip (run: %j)', run => {
    const { nodes, edges } = extractExceptionHandlers(loadSpec(), 'entrypoint', {
      runOf: () => run,
    })
    expect(nodes.map(node => [node.id, node.type])).toEqual([[GROUP, 'exceptionHandlerChip']])
    expect(nodes[0].data.run).toEqual(run)
    expect(nodes[0].data.footprint).toEqual(chipFootprint(nodes[0].data))
    expect(edges.map(edge => [edge.source, edge.sourceHandle, edge.target])).toEqual([
      ['1-fail-TASK', 'source-failure', GROUP],
    ])
  })

  test('hidden handlers draw nothing', () => {
    expect(extractExceptionHandlers(loadSpec(), 'entrypoint', { isVisible: () => false })).toEqual({
      nodes: [],
      edges: [],
    })
  })

  test('every group is listed whatever is drawn, with the node it belongs to', () => {
    const groups = listHandlerGroups(loadSpec(), 'entrypoint')
    expect(groups.map(group => group.groupId)).toEqual([GROUP])
    expect(rootSourceNodeId(GROUP)).toBe('1-fail-TASK')
    expect(rootSourceNodeId(`${GROUP}/handler:1-my-task-TASK:0`)).toBe('1-fail-TASK')
  })
})

test('a repeated throwing node shows its latest handler run, even when node runs arrive out of order', () => {
  const groups = listHandlerGroups(loadSpec(), 'entrypoint')
  const sourceRun = (position: number, handlerNumber: number) =>
    NodeRun.create({
      id: { position },
      nodeName: '1-fail-TASK',
      failures: [{ failureName: 'TASK_FAILURE', failureHandlerThreadrunId: handlerNumber }],
    })
  const child = NodeRun.create({ nodeName: '1-my-task-TASK' })
  const outputs = { '1-my-task-TASK': { value: { oneofKind: 'str' as const, str: 'handled' } } }
  const threads = [1, 2].map(number => ({
    ...ThreadRun.create({ number, threadSpecName: HANDLER, status: LHStatus.COMPLETED }),
    nodeRuns: number === 2 ? [child] : [],
    nodeOutputValues: number === 2 ? outputs : undefined,
  }))

  const runs = findHandlerRuns(groups, [sourceRun(8, 2), sourceRun(3, 1)], threads)

  expect(runs.get(GROUP)).toMatchObject({
    run: { number: 2, failureName: 'TASK_FAILURE' },
    nodeRuns: [child],
    nodeOutputValues: outputs,
  })
})

test('handlers catch failures the way the server matches them', () => {
  const specific = (name: string) =>
    FailureHandlerDef.create({ failureToCatch: { oneofKind: 'specificFailure', specificFailure: name } })
  const anyOf = (type: FailureHandlerDef_LHFailureType) =>
    FailureHandlerDef.create({ failureToCatch: { oneofKind: 'anyFailureOfType', anyFailureOfType: type } })

  expect(handlerCatches(specific('TASK_ERROR'), 'TASK_FAILURE')).toBe(true)
  expect(handlerCatches(specific('TASK_ERROR'), 'TIMEOUT')).toBe(true)
  expect(handlerCatches(specific('VAR_ERROR'), 'VAR_SUB_ERROR')).toBe(true)
  expect(handlerCatches(specific('TASK_FAILURE'), 'TIMEOUT')).toBe(false)
  expect(handlerCatches(specific('out-of-stock'), 'out-of-stock')).toBe(true)
  expect(handlerCatches(anyOf(FailureHandlerDef_LHFailureType.FAILURE_TYPE_ERROR), 'CHILD_FAILURE')).toBe(true)
  expect(handlerCatches(anyOf(FailureHandlerDef_LHFailureType.FAILURE_TYPE_ERROR), 'OUT_OF_STOCK')).toBe(false)
  expect(handlerCatches(anyOf(FailureHandlerDef_LHFailureType.FAILURE_TYPE_EXCEPTION), 'OUT_OF_STOCK')).toBe(true)
})

type Box = { x: number; y: number; w: number; h: number }
const overlaps = (a: Box, b: Box) => a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h
const LONG_NAME = 'exn-handler-a-really-long-handler-thread-name-that-would-clip-the-badge'

/** The same workflow, with the handler thread under a much longer name. */
const withLongHandlerName = (spec: WorkflowDefinition): WorkflowDefinition => {
  const thread = WfSpec.clone(spec as WfSpec).threadSpecs.entrypoint
  thread.nodes['1-fail-TASK'].failureHandlers[0].handlerSpecName = LONG_NAME
  return { ...spec, threadSpecs: { ...spec.threadSpecs, entrypoint: thread, [LONG_NAME]: spec.threadSpecs[HANDLER] } }
}

describe('handler layout', () => {
  const layout = async (spec: WorkflowDefinition, view?: HandlerView) => {
    const thread = spec.threadSpecs.entrypoint
    const handlers = extractExceptionHandlers(spec, 'entrypoint', { isExpanded: () => true, ...view })
    const nodes = [...extractNodes(thread), ...handlers.nodes]
    const edges = [...extractEdges(thread), ...handlers.edges]
    return { nodes, ...(await layoutDiagram(nodes, edges)) }
  }
  const rect = (box: { x?: number; y?: number; width?: number; height?: number }): Box => ({
    x: box.x!,
    y: box.y!,
    w: box.width!,
    h: box.height!,
  })

  test('the box fits its entry, nodes and exit with padding, and nothing more', async () => {
    const { boxes, frames } = await layout(loadSpec(), { runOf: () => handled })
    const frame = frames.get(GROUP)!
    const inside = ['0-entrypoint-ENTRYPOINT', '1-my-task-TASK', '2-exit-EXIT'].map(id =>
      rect(boxes.get(`${GROUP}/${id}`)!)
    )
    expect(frame.x).toBe(Math.min(...inside.map(b => b.x)) - HANDLER_PADDING)
    expect(frame.y).toBe(Math.min(...inside.map(b => b.y)) - HANDLER_PADDING - NODE_CAPTION_HEIGHT)
    expect(frame.x + frame.w).toBe(Math.max(...inside.map(b => b.x + b.w)) + HANDLER_PADDING)
    expect(frame.y + frame.h).toBe(Math.max(...inside.map(b => b.y + b.h)) + HANDLER_PADDING)
  })

  test('the header text never sizes the box', async () => {
    const short = (await layout(loadSpec(), { runOf: () => handled })).frames.get(GROUP)!
    const long = (await layout(withLongHandlerName(loadSpec()), { runOf: () => handled })).frames.get(GROUP)!
    const plain = (await layout(loadSpec())).frames.get(GROUP)!
    expect([long.w, long.h]).toEqual([short.w, short.h])
    expect([plain.w, plain.h]).toEqual([short.w, short.h])
  })

  test('the label row above the box is reserved: nothing else is placed or routed through it', async () => {
    const { nodes, boxes, frames, routes } = await layout(loadSpec(), { runOf: () => handled })
    const frame = frames.get(GROUP)!
    const data = nodes.find(node => node.id === GROUP)!.data as ExceptionHandlerData
    const labels: Box = {
      x: frame.x,
      y: frame.y - HANDLER_LABEL_BAND,
      w: Math.max(frame.w, handlerLabelWidth(data)),
      h: HANDLER_LABEL_BAND,
    }

    // Inside the space ELK laid out for the group...
    const group = rect(boxes.get(GROUP)!)
    expect(labels.x).toBeGreaterThanOrEqual(group.x)
    expect(labels.y).toBeGreaterThanOrEqual(group.y)
    expect(labels.x + labels.w).toBeLessThanOrEqual(group.x + group.w)

    // ...so it misses every node outside the handler and every edge.
    for (const node of nodes.filter(node => !node.data?.groupId && node.type !== 'exceptionHandler')) {
      expect(overlaps(labels, rect(boxes.get(node.id)!))).toBe(false)
    }
    for (const [id, route] of routes) {
      const points = route.points
      for (let i = 1; i < points.length; i++) {
        const [a, b] = [points[i - 1], points[i]]
        const segment = {
          x: Math.min(a.x, b.x),
          y: Math.min(a.y, b.y),
          w: Math.abs(a.x - b.x) || 1,
          h: Math.abs(a.y - b.y) || 1,
        }
        expect({ id, hit: overlaps(labels, segment) }).toEqual({ id, hit: false })
      }
    }
  })

  test('with real rendered sizes the box hugs the nodes and stays inside the reserved space', async () => {
    const { nodes, boxes } = await layout(loadSpec(), { runOf: () => handled })
    // As in the browser: a task draws 31px tall, centered in its 50px footprint.
    const measured = (node: { type?: string }) => (node.type === 'task' ? { w: 110, h: 31 } : undefined)
    const frame = handlerFrames(nodes, boxes, measured).get(GROUP)!
    const footprintFrame = handlerFrames(nodes, boxes).get(GROUP)!
    expect(frame.y + frame.h).toBeLessThan(footprintFrame.y + footprintFrame.h)

    const group = rect(boxes.get(GROUP)!)
    expect(frame.y - HANDLER_LABEL_BAND).toBeGreaterThanOrEqual(group.y)
    expect(frame.x).toBeGreaterThanOrEqual(group.x)
    expect(frame.x + frame.w).toBeLessThanOrEqual(group.x + group.w)
    expect(frame.y + frame.h).toBeLessThanOrEqual(group.y + group.h)
  })

  test('a label row wider than the box still gets its room', async () => {
    // An empty handler (entry straight to exit) is narrower than its labels.
    const spec = loadSpec()
    const handler = WfSpec.clone(spec as WfSpec).threadSpecs[HANDLER]
    delete handler.nodes['1-my-task-TASK']
    handler.nodes['0-entrypoint-ENTRYPOINT'].outgoingEdges[0].sinkNodeName = '2-exit-EXIT'
    const empty = { ...spec, threadSpecs: { ...spec.threadSpecs, [HANDLER]: handler } }
    const { nodes, boxes, frames } = await layout(empty, { runOf: () => handled })
    const frame = frames.get(GROUP)!
    const width = handlerLabelWidth(nodes.find(node => node.id === GROUP)!.data as ExceptionHandlerData)
    expect(width).toBeGreaterThan(frame.w)
    const group = rect(boxes.get(GROUP)!)
    expect(frame.x).toBe(group.x)
    expect(frame.x + width).toBeLessThanOrEqual(group.x + group.w)
  })
})

test('a collapsed handler lays out', async () => {
  const spec = loadSpec()
  const thread = spec.threadSpecs.entrypoint
  const handlers = extractExceptionHandlers(spec, 'entrypoint', { runOf: () => handled })
  const nodes = [...extractNodes(thread), ...handlers.nodes]
  const edges = [...extractEdges(thread), ...handlers.edges]
  const { boxes, routes } = await layoutDiagram(nodes, edges)
  expect(boxes.get(GROUP)).toBeDefined()
  expect(routes.get(`${GROUP}/throw`)).toBeDefined()
})

test('parallel server edges keep their identities but share one synthetic resume target', () => {
  const spec = loadSpec()
  const source = spec.threadSpecs.entrypoint.nodes['1-fail-TASK']
  source.outgoingEdges.push({ ...source.outgoingEdges[0] })
  const { edges } = extractExceptionHandlers(spec, 'entrypoint', { isExpanded: () => true })
  expect(edges.filter(edge => edge.data?.isResumeEdge)).toHaveLength(1)
  expect(new Set(edges.map(edge => edge.id)).size).toBe(edges.length)
  expect(source.outgoingEdges).toHaveLength(2)
  expect(extractEdges(spec.threadSpecs.entrypoint).filter(edge => edge.source === '1-fail-TASK')).toHaveLength(2)
})

test.each([false, true])(
  'polling invalidates layout only when displayed handler dimensions change (expanded: %s)',
  expanded => {
    const spec = loadSpec()
    const extract = (run: typeof handled) =>
      extractExceptionHandlers(spec, 'entrypoint', {
        isExpanded: () => expanded,
        runOf: () => run,
      }).nodes
    const before = extract({ ...handled, status: LHStatus.RUNNING, failureName: 'oops' })
    const unchanged = extract({
      ...handled,
      status: LHStatus.RUNNING,
      failureName: 'oops',
      failureMessage: 'new detail',
    })
    const after = extract({ ...handled, status: LHStatus.ERROR, failureName: 'payment-provider-unavailable' })
    expect(handlerDimensionsKey(unchanged)).toBe(handlerDimensionsKey(before))
    expect(handlerDimensionsKey(after)).not.toBe(handlerDimensionsKey(before))
    expect(expanded ? after[0].data.labelWidth : after[0].data.footprint.w).toBeGreaterThan(
      expanded ? before[0].data.labelWidth : before[0].data.footprint.w
    )
  }
)
