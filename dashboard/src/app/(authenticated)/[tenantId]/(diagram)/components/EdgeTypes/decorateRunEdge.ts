import { LHStatus, NodeRun, ThreadSpec, VariableValue } from 'littlehorse-client/proto'
import { Edge } from 'reactflow'
import type { HandlerRun } from '../ExceptionHandlers/exceptionHandlers'
import { getNodeRunTransitions } from './edgeConditionDisplay'
import type { DiagramEdgeData } from './extractEdges'

/** One ThreadRun drawn in the diagram: the open thread, or the handler ThreadRun an inlined group ran. */
export type EdgeScope = {
  spec?: ThreadSpec
  /** What the diagram prefixes to this ThreadSpec's node ids. */
  prefix: string
  nodeRuns?: NodeRun[]
  nodeOutputValues?: Record<string, VariableValue>
  transitions?: Map<string, Set<string>>
}

export const edgeScope = (
  spec: ThreadSpec | undefined,
  prefix: string,
  run?: { nodeRuns?: NodeRun[]; nodeOutputValues?: Record<string, VariableValue> }
): EdgeScope => ({
  spec,
  prefix,
  nodeRuns: run?.nodeRuns,
  nodeOutputValues: run?.nodeOutputValues,
  transitions: getNodeRunTransitions(run?.nodeRuns),
})

/**
 * Fades and animates a WfRun edge from the ThreadRun it belongs to: an edge
 * inside a handler group reads that handler ThreadRun's outputs and NodeRuns,
 * not the open thread's, whose nodes can share its names.
 */
export const decorateRunEdge = (
  edge: Edge<DiagramEdgeData>,
  scopeOf: (handlerGroupId?: string) => EdgeScope | undefined,
  runOf: (handlerGroupId: string) => HandlerRun | undefined
): Edge<DiagramEdgeData> => {
  if (!edge.data) return edge
  const {
    isConditionalBranchEdge: isBranch,
    isExceptionEdge,
    isResumeEdge,
    handlerGroupId,
    resumeFromNodeId,
    resumeSourceNodeId,
    resumeParentGroupId,
  } = edge.data
  const scope = scopeOf(handlerGroupId)
  if (isExceptionEdge) return { ...edge, data: { ...edge.data, fade: !runOf(handlerGroupId!) } }
  if (isResumeEdge) {
    // Match the particular failed visit, not transitions from other loop iterations.
    const run = runOf(handlerGroupId!)
    const parent = scopeOf(resumeParentGroupId)
    const source = parent?.nodeRuns?.find(
      nodeRun =>
        nodeRun.nodeName === resumeSourceNodeId &&
        nodeRun.failures.some(failure => failure.failureHandlerThreadrunId === run?.number)
    )
    const target = edge.target.slice(parent?.prefix.length ?? 0)
    const transitioned =
      source?.id !== undefined &&
      parent?.nodeRuns?.some(nodeRun => nodeRun.id?.position === source.id!.position + 1 && nodeRun.nodeName === target)
    const resumed =
      run?.status === LHStatus.COMPLETED &&
      transitioned &&
      !!scope?.nodeRuns?.some(nodeRun => nodeRun.nodeName === resumeFromNodeId)
    return { ...edge, data: { ...edge.data, fade: !resumed } }
  }
  if (!scope) return edge
  const source = edge.source.slice(scope.prefix.length)
  const target = edge.target.slice(scope.prefix.length)
  const parallel = scope.spec?.nodes[source]?.outgoingEdges.filter(e => e.sinkNodeName === target)
  const reached =
    isBranch && scope.transitions && parallel?.length === 1
      ? (scope.transitions.get(source)?.has(target) ?? false)
      : undefined
  return {
    ...edge,
    animated: isBranch ? reached === true : edge.animated,
    data: { ...edge.data, nodeOutputValues: scope.nodeOutputValues, fade: reached === false },
  }
}
