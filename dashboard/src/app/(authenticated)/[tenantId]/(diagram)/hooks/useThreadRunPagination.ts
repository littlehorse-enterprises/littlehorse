import { getArchivedThreadRun } from '@/app/actions/getArchivedThreadRun'
import { ThreadRun, VariableValue, WfRun } from 'littlehorse-client/proto'
import useSWR from 'swr'

export const THREAD_RUN_PAGE_SIZE = 10

export type NavigationState = 'Active' | 'Archived' | 'Queued'
export type NavigableThreadRun = ThreadRun & {
  navigationState: NavigationState
  /** Inputs a queued ThreadRun will start with; the only thing that tells queued fan-out runs apart. */
  inputVars?: Record<string, VariableValue>
}

const activeState = (thread: ThreadRun): NavigationState =>
  (thread as ThreadRun & { isArchived?: boolean }).isArchived ? 'Archived' : 'Active'

/** The ThreadRuns held in the WfRun itself, which can be searched without extra requests. */
export const getLoadedThreadRuns = (wfRun?: WfRun): NavigableThreadRun[] =>
  (wfRun?.threadRuns ?? []).map(thread => ({ ...thread, navigationState: activeState(thread) }))

type Props = { wfRun?: WfRun; numbers: number[]; tenantId: string }

/** Resolves ThreadRun numbers, fetching the archived or queued ones that the WfRun no longer holds. */
export const useThreadRuns = ({ wfRun, numbers, tenantId }: Props) => {
  const present = new Map(wfRun?.threadRuns.map(thread => [thread.number, thread]))
  const missing = numbers.filter(number => !present.has(number))
  const { data, isLoading } = useSWR(
    wfRun?.id && missing.length ? ['inactiveThreadRuns', tenantId, wfRun.id, missing] : null,
    async () =>
      Promise.all(
        missing.map(threadRunNumber => getArchivedThreadRun({ wfRunId: wfRun!.id!, tenantId, threadRunNumber }))
      )
  )
  const inactive = new Map(data?.flatMap(run => (run?.threadRun ? [[run.threadRun.number, run] as const] : [])))
  const threadRuns = numbers.flatMap((number): NavigableThreadRun[] => {
    const active = present.get(number)
    if (active) return [{ ...active, navigationState: activeState(active) }]
    const stored = inactive.get(number)
    if (!stored?.threadRun) return []
    if (stored.inactiveReason.oneofKind === 'queued')
      return [{ ...stored.threadRun, navigationState: 'Queued', inputVars: stored.inactiveReason.queued?.inputVars }]
    return [{ ...stored.threadRun, navigationState: 'Archived' }]
  })
  return { threadRuns, isLoading: missing.length > 0 && isLoading }
}

type PageProps = Omit<Props, 'numbers'> & {
  page: number
  /** The ordered numbers to page through. Defaults to every ThreadRun in the WfRun. */
  numbers?: number[]
  /** Skip the inactive lookups, e.g. while the list is not on screen. */
  paused?: boolean
  pageSize?: number
}

export const useThreadRunPagination = ({
  wfRun,
  page,
  tenantId,
  numbers,
  paused,
  pageSize = THREAD_RUN_PAGE_SIZE,
}: PageProps) => {
  const all = numbers ?? Array.from({ length: (wfRun?.greatestThreadrunNumber ?? -1) + 1 }, (_, i) => i)
  const totalPages = Math.max(1, Math.ceil(all.length / pageSize))
  const start = (page - 1) * pageSize
  const pageNumbers = paused ? [] : all.slice(start, start + pageSize)
  return { ...useThreadRuns({ wfRun, numbers: pageNumbers, tenantId }), totalPages, pageNumbers }
}
