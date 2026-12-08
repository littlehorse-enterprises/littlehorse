import type { ThreadRunWithNodeRuns } from '@/app/actions/getWfRun'
import { WorkflowDefinition } from '@/types'
import {
  FailureHandlerDef,
  FailureHandlerDef_LHFailureType,
  LHStatus,
  NodeRun,
  ThreadSpec,
  VariableValue,
} from 'littlehorse-client/proto'
import { Edge, MarkerType, Node } from 'reactflow'
import { extractEdges, type DiagramEdgeData } from '../EdgeTypes/extractEdges'
import { extractNodes } from '../NodeTypes/extractNodes'

export const EXCEPTION_COLOR = '#f43f5e'

export type HandlerRun = {
  number: number
  status: LHStatus
  failureName: string
  failureMessage: string
}

export type ExceptionHandlerData = {
  groupId: string
  /** The handler box this one is nested in, if the throwing node is itself inside a handler. */
  parentGroupId?: string
  /** The throwing node's id in its own ThreadSpec. */
  sourceNodeId: string
  handlerIndex: number
  failureHandlers: FailureHandlerDef[]
  handlerSpecName: string
  catchLabel: string
  rethrows: boolean
  size?: { w: number; h: number }
  /** Width of the label row drawn just above the box; the layout reserves room for it. */
  labelWidth?: number
  /** A collapsed chip's fixed footprint. */
  footprint?: { w: number; h: number }
  run?: HandlerRun
  fade?: boolean
}

/** The handler ThreadRun an inlined group ran, with what its edges and nodes are decorated from. */
export type HandlerRunState = {
  run: HandlerRun
  nodeRuns: NodeRun[]
  nodeOutputValues?: Record<string, VariableValue>
}

export type HandlerChildData = {
  groupId: string
  specNodeId: string
}

export const catchLabel = (handler: FailureHandlerDef): string => {
  const toCatch = handler.failureToCatch
  if (toCatch.oneofKind === 'specificFailure') return toCatch.specificFailure
  if (toCatch.oneofKind === 'anyFailureOfType')
    return toCatch.anyFailureOfType === FailureHandlerDef_LHFailureType.FAILURE_TYPE_ERROR
      ? 'any ERROR'
      : 'any EXCEPTION'
  return 'any failure'
}

// The server's reserved ERROR names (LHConstants.RESERVED_EXCEPTION_NAMES);
// anything else is a user-defined EXCEPTION.
const ERROR_NAMES = new Set([
  'CHILD_FAILURE',
  'VAR_SUB_ERROR',
  'VAR_MUTATION_ERROR',
  'TASK_FAILURE',
  'TIMEOUT',
  'VAR_ERROR',
  'TASK_ERROR',
  'INTERNAL_ERROR',
  'USER_TASK_CANCELLED',
])

// Umbrella names a handler can catch, as FailureHandlerDefModel.doesHandle matches them.
const CAUGHT_BY: Record<string, string[]> = {
  TASK_ERROR: ['TASK_FAILURE', 'TIMEOUT'],
  VAR_ERROR: ['VAR_MUTATION_ERROR', 'VAR_SUB_ERROR'],
}

export const handlerCatches = (handler: FailureHandlerDef, failureName: string): boolean => {
  const toCatch = handler.failureToCatch
  if (toCatch.oneofKind === 'specificFailure')
    return toCatch.specificFailure === failureName || !!CAUGHT_BY[toCatch.specificFailure]?.includes(failureName)
  if (toCatch.oneofKind === 'anyFailureOfType')
    return (
      (toCatch.anyFailureOfType === FailureHandlerDef_LHFailureType.FAILURE_TYPE_ERROR) === ERROR_NAMES.has(failureName)
    )
  return true
}

const isFailingExit = (spec: ThreadSpec, nodeId: string) => {
  const result = spec.nodes[nodeId]?.node
  return result?.oneofKind === 'exit' && result.exit.result.oneofKind === 'failureDef'
}

// Guards against a handler whose own nodes are handled by itself.
const MAX_HANDLER_DEPTH = 4

/** What the diagram currently shows of each handler group. */
export type HandlerView = {
  /** Groups left out entirely (with everything nested in them). Defaults to drawing every group. */
  isVisible?: (groupId: string) => boolean
  /** Visible groups start as chips until expanded. */
  isExpanded?: (groupId: string) => boolean
  /** The handler ThreadRun that ran for a group, when looking at a WfRun. */
  runOf?: (groupId: string) => HandlerRun | undefined
}

/** The top-level node whose handlers a group belongs to (nested groups belong to the same node). */
export const rootSourceNodeId = (groupId: string): string | undefined =>
  /^handler:(.+):\d+$/.exec(groupId.split('/')[0])?.[1]

/**
 * Inlines every node-level failure handler of `threadName` next to the node
 * that can throw, BPMN-style: the handler ThreadSpec becomes a box holding
 * its own entry, nodes and exits; an exception edge leaves the throwing node
 * from below into the handler's entry, and resume edges run from the
 * handler's normal exits back to wherever the throwing node would have gone
 * next. A failing exit (rethrow) has no resume edge. Nodes inside a handler
 * can have handlers of their own, which nest as boxes inside that handler's
 * box. A collapsed handler is a single chip instead of a box.
 */
export const extractExceptionHandlers = (
  spec: WorkflowDefinition,
  threadName: string,
  view: HandlerView = {}
): { nodes: Node[]; edges: Edge<DiagramEdgeData>[] } => {
  const nodes: Node[] = []
  const edges: Edge<DiagramEdgeData>[] = []
  const { isVisible = () => true, isExpanded = () => false, runOf = () => undefined } = view

  /**
   * `idOf` maps a node of `threadSpec` to its diagram id.
   */
  const inline = (threadSpec: ThreadSpec, idOf: (id: string) => string, parentGroupId?: string, depth = 0) => {
    if (depth >= MAX_HANDLER_DEPTH) return
    for (const [sourceNodeId, sourceNode] of Object.entries(threadSpec.nodes)) {
      sourceNode.failureHandlers.forEach((handler, index) => {
        const handlerSpec = spec.threadSpecs[handler.handlerSpecName]
        if (!handlerSpec) return
        const groupId = `${parentGroupId ? `${parentGroupId}/` : ''}handler:${sourceNodeId}:${index}`
        if (!isVisible(groupId)) return
        const childId = (id: string) => `${groupId}/${id}`

        const entrypointId = Object.keys(handlerSpec.nodes).find(
          id => handlerSpec.nodes[id].node.oneofKind === 'entrypoint'
        )
        if (!entrypointId) return
        const isExit = (id: string) => handlerSpec.nodes[id]?.node.oneofKind === 'exit'
        const resumingExits = Object.keys(handlerSpec.nodes).filter(id => isExit(id) && !isFailingExit(handlerSpec, id))
        const resumeTargets = [...new Set(sourceNode.outgoingEdges.map(next => idOf(next.sinkNodeName)))]

        const data: ExceptionHandlerData = {
          groupId,
          parentGroupId,
          sourceNodeId,
          handlerIndex: index,
          failureHandlers: sourceNode.failureHandlers,
          handlerSpecName: handler.handlerSpecName,
          catchLabel: catchLabel(handler),
          rethrows: resumingExits.length === 0,
          run: runOf(groupId),
        }

        if (!isExpanded(groupId)) {
          nodes.push({
            id: groupId,
            type: 'exceptionHandlerChip',
            position: { x: 0, y: 0 },
            selectable: false,
            focusable: false,
            data: { ...data, footprint: chipFootprint(data) },
          })
          edges.push(
            flowEdge(`${groupId}/throw`, idOf(sourceNodeId), groupId, 'source-failure', EXCEPTION_COLOR, {
              isExceptionEdge: true,
              handlerGroupId: groupId,
            })
          )
          return
        }

        nodes.push({
          id: groupId,
          type: 'exceptionHandler',
          position: { x: 0, y: 0 },
          selectable: false,
          focusable: false,
          zIndex: 0,
          data: { ...data, labelWidth: handlerLabelWidth(data) },
        })

        for (const child of extractNodes(handlerSpec)) {
          nodes.push({
            ...child,
            id: childId(child.id),
            data: { ...child.data, groupId, specNodeId: child.id } as typeof child.data & HandlerChildData,
          })
        }

        for (const edge of extractEdges(handlerSpec)) {
          edges.push({
            ...edge,
            id: childId(edge.id),
            source: childId(edge.source),
            target: childId(edge.target),
            data: { ...edge.data!, handlerGroupId: groupId },
          })
        }

        edges.push(
          flowEdge(`${groupId}/throw`, idOf(sourceNodeId), childId(entrypointId), 'source-failure', EXCEPTION_COLOR, {
            isExceptionEdge: true,
            handlerGroupId: groupId,
          })
        )

        resumingExits.forEach(exitId =>
          resumeTargets.forEach(target =>
            edges.push(
              flowEdge(`${groupId}/resume-${exitId}-${target}`, childId(exitId), target, 'source-0', undefined, {
                isResumeEdge: true,
                handlerGroupId: groupId,
                resumeFromNodeId: exitId,
                resumeSourceNodeId: sourceNodeId,
                resumeParentGroupId: parentGroupId,
              })
            )
          )
        )

        inline(handlerSpec, childId, groupId, depth + 1)
      })
    }
  }

  const threadSpec = spec.threadSpecs[threadName]
  if (threadSpec) inline(threadSpec, id => id)
  return { nodes, edges }
}

/** Every handler group of a thread, expanded, whether or not it is drawn. */
export const listHandlerGroups = (spec: WorkflowDefinition, threadName: string): ExceptionHandlerData[] =>
  extractExceptionHandlers(spec, threadName, { isExpanded: () => true })
    .nodes.filter(node => node.type === 'exceptionHandler')
    .map(node => node.data as ExceptionHandlerData)

export const RUN_STATE: Partial<Record<LHStatus, { text: string; className: string }>> = {
  [LHStatus.COMPLETED]: { text: 'handled', className: 'bg-emerald-100 text-emerald-800' },
  [LHStatus.RUNNING]: { text: 'handling', className: 'bg-blue-100 text-blue-800' },
  [LHStatus.ERROR]: { text: 'handler failed', className: 'bg-red-100 text-red-800' },
  [LHStatus.EXCEPTION]: { text: 'rethrown', className: 'bg-red-100 text-red-800' },
  [LHStatus.HALTED]: { text: 'halted', className: 'bg-gray-100 text-gray-800' },
}

/** The badge a handler shows next to its name, if any. */
export const handlerBadge = (data: Pick<ExceptionHandlerData, 'run' | 'rethrows'>) =>
  data.run
    ? RUN_STATE[data.run.status]
    : data.rethrows
      ? { text: 'rethrows', className: 'bg-red-100 text-red-800' }
      : undefined

// Footprints are estimated from text length like nodeDimensions does,
// erring wide: 9px mono text runs about 6px a character, 8px
// uppercase badges about 5.6px.
const monoWidth = (text: string) => Math.ceil(text.length * 6) + 8
const badgeWidth = (text?: string) => (text ? Math.ceil(text.length * 5.6) + 8 : 0)

/** Space between a handler box's border and the nodes inside it. */
export const HANDLER_PADDING = 24
/** Height of the label row above a handler box, including its gap to the border. */
export const HANDLER_LABEL_BAND = 20
/** The ENTRY / TASK / EXIT caption every node draws just above itself. */
export const NODE_CAPTION_HEIGHT = 14
const LABEL_GAP = 12

/**
 * Width of the row above an expanded handler box: the "On <failure>" label
 * (toggle, icon, "On", the failure) at the left and the status badge at the
 * right. It never sizes the box; the layout only keeps the row clear.
 */
export const handlerLabelWidth = (data: ExceptionHandlerData): number => {
  const label = data.run ? data.run.failureName : data.catchLabel
  const onLabel = 12 + 10 + 14 + monoWidth(label) + 3 * 4
  const badge = badgeWidth(handlerBadge(data)?.text)
  return onLabel + (badge ? LABEL_GAP + badge : 0)
}

export const CHIP_HEIGHT = 22

/** A collapsed handler: icon, the failure, its badge and the expand toggle. */
export const chipFootprint = (data: ExceptionHandlerData): { w: number; h: number } => {
  const label = data.run ? data.run.failureName : data.catchLabel
  const badge = badgeWidth(handlerBadge(data)?.text)
  return { w: 12 + 10 + monoWidth(label) + (badge ? badge + 4 : 0) + 12 + 3 * 4, h: CHIP_HEIGHT }
}

const flowEdge = (
  id: string,
  source: string,
  target: string,
  sourceHandle: string,
  color: string | undefined,
  flags: Pick<
    DiagramEdgeData,
    | 'isExceptionEdge'
    | 'isResumeEdge'
    | 'handlerGroupId'
    | 'resumeFromNodeId'
    | 'resumeSourceNodeId'
    | 'resumeParentGroupId'
  >
): Edge<DiagramEdgeData> => ({
  id,
  source,
  target,
  type: 'custom',
  sourceHandle,
  targetHandle: 'target-0',
  data: {
    sinkNodeName: target,
    variableMutations: [],
    edgeCondition: { oneofKind: undefined },
    ...flags,
  },
  markerEnd: { type: MarkerType.ArrowClosed, ...(color && { color }) },
  animated: true,
})

/**
 * For each inlined handler group, the handler ThreadRun the server actually
 * started for the throwing node (latest attempt wins). The server runs the
 * first FailureHandlerDef that catches the failure, so the group is the first
 * one whose catch matches and whose ThreadSpec is the one that ran. A nested
 * group looks for its throwing node among its parent handler's NodeRuns.
 */
export const findHandlerRuns = (
  handlerGroups: ExceptionHandlerData[],
  threadNodeRuns: NodeRun[] | undefined,
  threadRuns: ThreadRunWithNodeRuns[]
): Map<string, HandlerRunState> => {
  const result = new Map<string, HandlerRunState>()
  // extractExceptionHandlers emits parents before the groups nested in them.
  for (const group of handlerGroups) {
    const containerRuns = group.parentGroupId ? result.get(group.parentGroupId)?.nodeRuns : threadNodeRuns
    const sourceRuns = (containerRuns ?? [])
      .filter(nodeRun => nodeRun.nodeName === group.sourceNodeId)
      .sort((a, b) => (a.id?.position ?? 0) - (b.id?.position ?? 0))
    for (const nodeRun of sourceRuns) {
      for (const failure of nodeRun.failures) {
        if (failure.failureHandlerThreadrunId === undefined) continue
        const handlerThread = threadRuns.find(tr => tr.number === failure.failureHandlerThreadrunId)
        if (!handlerThread) continue
        const index = group.failureHandlers.findIndex(
          h => h.handlerSpecName === handlerThread.threadSpecName && handlerCatches(h, failure.failureName)
        )
        if (index !== group.handlerIndex) continue
        result.set(group.groupId, {
          run: {
            number: handlerThread.number,
            status: handlerThread.status,
            failureName: failure.failureName,
            failureMessage: failure.message,
          },
          nodeRuns: handlerThread.nodeRuns,
          nodeOutputValues: handlerThread.nodeOutputValues,
        })
      }
    }
  }
  return result
}

/** Only changed dimensions require a new layout; other poll updates decorate in place. */
export const handlerDimensionsKey = (nodes: Node[]): string =>
  JSON.stringify(
    nodes
      .filter(node => node.type?.startsWith('exceptionHandler'))
      .map(node => [node.id, node.data.footprint, node.data.labelWidth])
  )
