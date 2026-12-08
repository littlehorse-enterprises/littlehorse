import { Edge as EdgeProto, ThreadSpec, VariableValue } from 'littlehorse-client/proto'
import { Edge, MarkerType } from 'reactflow'
import { isNopConditionalBranch } from './edgeConditionDisplay'
import type { EdgeRoute } from './elkRoute'

export type DiagramEdgeData = EdgeProto & {
  isConditionalBranchEdge?: boolean
  isExceptionEdge?: boolean
  isResumeEdge?: boolean
  /** A resume edge's handler exit, by its id in the handler ThreadSpec. */
  resumeFromNodeId?: string
  /** The throwing node and its containing handler, if nested. */
  resumeSourceNodeId?: string
  resumeParentGroupId?: string
  handlerGroupId?: string
  fade?: boolean
  nodeOutputValues?: Record<string, VariableValue>
  route?: EdgeRoute
}

export const extractEdges = (spec: ThreadSpec): Edge<DiagramEdgeData>[] => {
  return Object.entries(spec.nodes).flatMap(([source, node]) => {
    const isNopBranch = node.node.oneofKind === 'nop' && isNopConditionalBranch(node.outgoingEdges)
    return node.outgoingEdges.map((edge, index) => {
      return {
        id: `${source}-${edge.sinkNodeName}-${index}`,
        source,
        type: 'custom',
        target: edge.sinkNodeName,
        data: { ...edge, isConditionalBranchEdge: isNopBranch },
        sourceHandle: 'source-0',
        targetHandle: 'target-0',
        markerEnd: {
          type: MarkerType.ArrowClosed,
        },
        animated: true,
      }
    })
  })
}
