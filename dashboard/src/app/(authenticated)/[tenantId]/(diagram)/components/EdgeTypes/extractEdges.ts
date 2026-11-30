import { Edge as EdgeProto, ThreadSpec, VariableValue } from 'littlehorse-client/proto'
import { Edge, MarkerType } from 'reactflow'
import { isNopConditionalBranch } from './edgeConditionDisplay'
import type { EdgeRoute } from './elkRoute'

export type DiagramEdgeData = EdgeProto & {
  isElseEdge?: boolean
  isConditionalBranchEdge?: boolean
  fade?: boolean
  nodeOutputValues?: Record<string, VariableValue>
  route?: EdgeRoute
}

export const extractEdges = (spec: ThreadSpec): Edge<DiagramEdgeData>[] => {
  return Object.entries(spec.nodes).flatMap(([source, node]) => {
    const isNopBranch = node.node.oneofKind === 'nop' && isNopConditionalBranch(node.outgoingEdges)
    const firstUnconditional = node.outgoingEdges.findIndex(edge => edge.edgeCondition.oneofKind === undefined)
    return node.outgoingEdges.map((edge, index) => {
      const isElseEdge = index > 0 && index === firstUnconditional && index === node.outgoingEdges.length - 1
      return {
        id: `${source}-${edge.sinkNodeName}-${index}`,
        source,
        type: 'custom',
        target: edge.sinkNodeName,
        data: { ...edge, isElseEdge, isConditionalBranchEdge: isNopBranch },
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
