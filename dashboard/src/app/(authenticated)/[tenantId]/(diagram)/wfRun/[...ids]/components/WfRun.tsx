'use client'
import { Diagram } from '@/app/(authenticated)/[tenantId]/(diagram)/components/Diagram'
import { ThreadType } from '@/app/(authenticated)/[tenantId]/(diagram)/context'
import { Navigation } from '@/app/(authenticated)/[tenantId]/components/Navigation'
import { getWfRun, WfRunResponse } from '@/app/actions/getWfRun'
import { routes } from '@/app/routes'
import { wfRunIdToPath } from '@/app/utils'
import { Separator } from '@/components/ui/separator'
import { useWhoAmI } from '@/contexts/WhoAmIContext'
import { FC, useCallback, useMemo, useState } from 'react'
import { useSearchParams } from 'next/navigation'
import useSWR from 'swr'
import { ChildWorkflows } from './ChildWorkflows'
import { Details } from './Details'
import { Variables } from './Variables'

export const WfRun: FC<WfRunResponse> = wfRunData => {
  const { tenantId } = useWhoAmI()
  const wfRunId = wfRunData.wfRun.id
  const searchParams = useSearchParams()
  const selectedNumber = searchParams.get('threadRunNumber')
  const threadRunNumber = selectedNumber === null ? undefined : Number(selectedNumber)
  const swrKey = wfRunId ? `wfRun/${tenantId}/${wfRunIdToPath(wfRunId)}/${selectedNumber ?? 'entrypoint'}` : null

  const { data } = useSWR(swrKey, async () => await getWfRun({ wfRunId: wfRunId!, tenantId, threadRunNumber }), {
    fallbackData: wfRunData,
  })
  const { wfSpec, wfRun, variables, variablesTooLarge } = data ?? wfRunData

  const initialThread = useMemo<ThreadType>(() => {
    const tr = wfRun.threadRuns.find(t => t.number === wfRun.greatestThreadrunNumber)
    return {
      name: tr?.threadSpecName ?? wfSpec.entrypointThreadName,
      number: wfRun.greatestThreadrunNumber,
    }
  }, [wfRun.greatestThreadrunNumber, wfRun.threadRuns, wfSpec.entrypointThreadName])

  const [selectedThread, setSelectedThread] = useState<ThreadType>(initialThread)

  const onThreadChange = useCallback((thread: ThreadType) => {
    setSelectedThread(thread)
  }, [])

  const variableDefs = useMemo(() => {
    if (!wfSpec) return []
    const threadSpec = wfSpec.threadSpecs[selectedThread.name]
    if (!threadSpec) return []
    return threadSpec.variableDefs ?? []
  }, [wfSpec, selectedThread.name])

  const wfSpecUrl = useMemo(() => {
    if (wfRun.wfSpecSource.oneofKind !== 'wfSpecId') return undefined
    const { name, majorVersion, revision } = wfRun.wfSpecSource.wfSpecId
    return routes.wfSpec.detailWithRevision(name, majorVersion, revision)
  }, [wfRun.wfSpecSource])

  if (!wfRunId) {
    return null
  }

  return (
    <div className="mb-16">
      {wfSpecUrl && <Navigation href={wfSpecUrl} title="Go back to WfSpec" />}

      <Details {...wfRun} selectedThread={selectedThread} />

      <Diagram
        spec={wfSpec}
        definitionId={wfSpecUrl ?? `inline/${wfRunIdToPath(wfRunId)}`}
        wfRun={wfRun}
        onThreadChange={onThreadChange}
        variables={variables}
      />

      {wfRun.id && (
        <>
          <Variables
            variableDefs={variableDefs}
            variables={variables}
            variablesTooLarge={variablesTooLarge}
            thread={selectedThread}
            wfRunId={wfRun.id}
          />
          <Separator className="mb-4 mt-4" />
          <ChildWorkflows parentWfRunId={wfRun.id} spec={wfSpec} />
        </>
      )}
    </div>
  )
}
