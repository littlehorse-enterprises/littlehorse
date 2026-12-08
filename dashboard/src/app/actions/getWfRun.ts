'use server'

import { lhClient } from '@/app/lhClient'
import { WorkflowDefinition } from '@/types'
import { isResourceExhausted } from 'littlehorse-client'
import { NodeRun, TaskRun, ThreadRun, Variable, VariableValue, WfRun, WfRunId } from 'littlehorse-client/proto'
import { buildNodeOutputValuesFromNodeRuns, getConditionTaskRunIds } from '@/app/utils/taskRunOutput'
import { getInheritedVariables } from './getInheritedVariables'
import { handlerCatches } from '@/app/utils/handlerCatches'

type Props = {
  wfRunId: WfRunId
  tenantId: string
  includeNodeOutputs?: boolean
  includeHandlerRuns?: boolean
  threadRunNumber?: number
}

const FETCH_CONCURRENCY = 10

export type ThreadRunWithNodeRuns = ThreadRun & {
  isArchived?: boolean
  nodeRuns: NodeRun[]
  nodeOutputValues?: Record<string, VariableValue>
}

export type WfRunResponse = {
  wfRun: WfRun & { threadRuns: ThreadRunWithNodeRuns[] }
  wfSpec: WorkflowDefinition
  variables: Variable[]
  variablesTooLarge: boolean
}
export const getWfRun = async ({
  wfRunId,
  tenantId,
  includeNodeOutputs = true,
  includeHandlerRuns = true,
  threadRunNumber,
}: Props): Promise<WfRunResponse> => {
  const client = await lhClient({ tenantId })
  const wfRun = await client.getWfRun(wfRunId)
  const source = wfRun.wfSpecSource
  if (source.oneofKind === undefined || (source.oneofKind === 'isInline' && !source.isInline)) {
    throw new Error('WfRun has no valid workflow definition source')
  }
  const [wfSpec, nodeRuns, ownVariables] = await Promise.all([
    source.oneofKind === 'wfSpecId' ? client.getWfSpec(source.wfSpecId) : client.getInlineWfSpec(wfRunId),
    listAllNodeRuns(client, wfRunId),
    client.listVariables({ wfRunId }).then(
      ({ results }) => ({ results, tooLarge: false }),
      error => {
        if (isResourceExhausted(error)) return { results: [] as Variable[], tooLarge: true }
        throw error
      }
    ),
  ])

  // The selected ThreadRun, and every failure handler a NodeRun names, may have been archived:
  // the diagram still needs them to show that thread and how each failure was handled.
  const selectedNumber =
    threadRunNumber !== undefined && Number.isInteger(threadRunNumber) && threadRunNumber >= 0 ? threadRunNumber : 0
  const visited = new Set<number>()
  let wanted = [selectedNumber]
  while (wanted.length > 0) {
    const current = wanted.filter(number => !visited.has(number))
    current.forEach(number => visited.add(number))
    const missing = current.filter(number => !wfRun.threadRuns.some(thread => thread.number === number))
    for (let i = 0; i < missing.length; i += FETCH_CONCURRENCY) {
      const inactive = await Promise.all(
        missing
          .slice(i, i + FETCH_CONCURRENCY)
          .map(number => client.getInactiveThreadRun({ wfRunId, threadRunNumber: number }).catch(() => undefined))
      )
      for (const run of inactive) {
        if (run?.inactiveReason.oneofKind === 'archived' && run.threadRun) {
          wfRun.threadRuns.push({ ...run.threadRun, isArchived: true } as ThreadRunWithNodeRuns)
        }
      }
    }
    wanted = includeHandlerRuns
      ? current.flatMap(number => {
          const thread = wfRun.threadRuns.find(thread => thread.number === number)
          const threadSpec = thread && wfSpec.threadSpecs[thread.threadSpecName]
          if (!threadSpec) return []
          const latest = new Map<string, number>()
          for (const nodeRun of nodeRuns
            .filter(run => run.id?.threadRunNumber === number)
            .sort((a, b) => (a.id?.position ?? 0) - (b.id?.position ?? 0))) {
            const handlers = threadSpec.nodes[nodeRun.nodeName]?.failureHandlers ?? []
            for (const failure of nodeRun.failures) {
              if (failure.failureHandlerThreadrunId === undefined) continue
              const index = handlers.findIndex(handler => handlerCatches(handler, failure.failureName))
              if (index >= 0) latest.set(`${nodeRun.nodeName}:${index}`, failure.failureHandlerThreadrunId)
            }
          }
          return [...latest.values()]
        })
      : []
  }

  const entrypointThreadRun =
    wfRun.threadRuns.find(tr => tr.number === 0) ??
    wfRun.threadRuns.find(tr => tr.threadSpecName === wfSpec.entrypointThreadName)
  const inheritedVariables = entrypointThreadRun
    ? await getInheritedVariables(
        wfRunId,
        wfSpec.threadSpecs[entrypointThreadRun.threadSpecName].variableDefs,
        tenantId
      )
    : { variables: [], tooLarge: false }

  const taskRunIds = includeNodeOutputs ? getConditionTaskRunIds(wfSpec, nodeRuns) : []
  const taskRunsByGuid = new Map<string, TaskRun>()
  // Outputs enrich the diagram; a missing or unavailable task must not hide the workflow.
  for (let i = 0; i < taskRunIds.length; i += FETCH_CONCURRENCY) {
    await Promise.all(
      taskRunIds.slice(i, i + FETCH_CONCURRENCY).map(async id => {
        try {
          taskRunsByGuid.set(id.taskGuid, await client.getTaskRun(id))
        } catch (error) {
          console.error('Error getting task output for diagram', id, error)
        }
      })
    )
  }

  const threadRuns = wfRun.threadRuns.map(threadRun => mergeThreadRunsWithNodeRuns(threadRun, nodeRuns, taskRunsByGuid))
  return {
    wfRun: { ...wfRun, threadRuns },
    wfSpec,
    variables: [...ownVariables.results, ...inheritedVariables.variables],
    variablesTooLarge: ownVariables.tooLarge || inheritedVariables.tooLarge,
  }
}

const listAllNodeRuns = async (client: Awaited<ReturnType<typeof lhClient>>, wfRunId: WfRunId): Promise<NodeRun[]> => {
  const nodeRuns: NodeRun[] = []
  let bookmark: Uint8Array | undefined
  do {
    const page = await client.listNodeRuns({ wfRunId, bookmark })
    nodeRuns.push(...page.results)
    bookmark = page.bookmark
  } while (bookmark && bookmark.length > 0)
  return nodeRuns
}

const mergeThreadRunsWithNodeRuns = (
  threadRun: ThreadRun,
  nodeRuns: NodeRun[],
  taskRunsByGuid: Map<string, TaskRun>
): ThreadRunWithNodeRuns => {
  const threadNodeRuns = nodeRuns.filter(
    nodeRun => nodeRun.threadSpecName === threadRun.threadSpecName && nodeRun.id?.threadRunNumber === threadRun.number
  )
  return {
    ...threadRun,
    nodeRuns: threadNodeRuns,
    nodeOutputValues: buildNodeOutputValuesFromNodeRuns(threadNodeRuns, taskRunsByGuid),
  }
}
