import { useEffect } from 'react'
import type { NodeInContext } from '../context'
import {
  rootSourceNodeId,
  type ExceptionHandlerData,
  type HandlerChildData,
} from '../components/ExceptionHandlers/exceptionHandlers'

/** All selection paths share the context, including default and sidebar selection. */
export const useHandlerInspection = (
  node: NodeInContext,
  enabled: boolean,
  groups: ExceptionHandlerData[],
  inspected: string | undefined,
  inspect: (id: string | undefined) => void
) => {
  useEffect(() => {
    if (!enabled) return
    const groupId = (node?.data as Partial<HandlerChildData> | undefined)?.groupId
    const root = groupId ? rootSourceNodeId(groupId) : node?.id
    const next = groups.some(group => !group.parentGroupId && group.sourceNodeId === root) ? root : undefined
    if (next !== inspected) inspect(next)
  }, [node, enabled, groups, inspected, inspect])
}
