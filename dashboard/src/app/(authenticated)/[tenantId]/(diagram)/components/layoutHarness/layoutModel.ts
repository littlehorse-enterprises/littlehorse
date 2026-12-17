import { ThreadSpec } from 'littlehorse-client/proto'
import { Position } from 'reactflow'
import { nodeDimensions } from '../nodeDimensions'
import { extractEdges } from '../EdgeTypes/extractEdges'
import { edgeLabelSize } from '../EdgeTypes/edgeLabel'
import { extractNodes } from '../NodeTypes/extractNodes'
import { layoutDiagram } from '../graphLayout'
import { snapEdgeRoute } from '../EdgeTypes/elkRoute'
import { Polyline, Rect } from './geometry'

export interface SceneNode {
  id: string
  type: string
  rect: Rect
}

export interface SceneEdge {
  id: string
  source: string
  target: string
  targetHandle: string
  hasLabel: boolean
  labelRect?: Rect
  polyline: Polyline
  paths: Polyline[]
  missingSourceHandle: boolean
  missingTargetHandle: boolean
}

export interface Scene {
  nodes: SceneNode[]
  edges: SceneEdge[]
}

export const rendersHandle = (nodeType: string, type: 'source' | 'target', id: string): boolean => {
  if (type === 'target') return nodeType !== 'entrypoint' && id === 'target-0'
  return id === 'source-0'
}

export const buildScene = async (threadSpec: ThreadSpec): Promise<Scene> => {
  const spec = ThreadSpec.clone(threadSpec)
  const rfNodes = extractNodes(spec)
  const rfEdges = extractEdges(spec)
  const { graph, routes } = await layoutDiagram(rfNodes, rfEdges)
  const positioned = new Map((graph.children ?? []).map(child => [child.id, child]))
  const nodes: SceneNode[] = rfNodes.map(node => {
    const elkNode = positioned.get(node.id)
    if (!elkNode) throw new Error(`ELK did not position node ${node.id}`)
    const { w, h } = nodeDimensions(node.type, node.id)
    return { id: node.id, type: node.type ?? 'task', rect: { x: elkNode.x!, y: elkNode.y!, w, h } }
  })
  const byId = new Map(nodes.map(node => [node.id, node]))
  const edges: SceneEdge[] = rfEdges.map(edge => {
    const planned = routes.get(edge.id)
    if (!planned) throw new Error(`ELK did not route edge ${edge.id}`)
    const source = byId.get(edge.source)!.rect
    const target = byId.get(edge.target)!.rect
    const route = snapEdgeRoute(
      planned,
      { x: source.x + source.w, y: source.y + source.h / 2 },
      { x: target.x, y: target.y + target.h / 2 },
      Position.Right,
      Position.Left
    )
    const size = edgeLabelSize(edge.data)
    const labelRect =
      size && route.labelPoint
        ? { x: route.labelPoint.x - size.w / 2, y: route.labelPoint.y - size.h / 2, ...size }
        : undefined
    return {
      id: edge.id,
      source: edge.source,
      target: edge.target,
      targetHandle: edge.targetHandle ?? 'target-0',
      hasLabel: size !== undefined,
      labelRect,
      polyline: route.points,
      paths: route.paths,
      missingSourceHandle: !rendersHandle(byId.get(edge.source)!.type, 'source', edge.sourceHandle!),
      missingTargetHandle: !rendersHandle(byId.get(edge.target)!.type, 'target', edge.targetHandle!),
    }
  })
  return { nodes, edges }
}
