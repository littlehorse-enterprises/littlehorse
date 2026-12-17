import { formatDurationMs, getVariableValue, toDate } from '@/app/utils'
import { LHStatus, NodeRun, ThreadType, Variable, VariableValue, WfRun } from 'littlehorse-client/proto'
import { getLoadedThreadRuns, NavigableThreadRun } from '../hooks/useThreadRunPagination'

export type FacetKey = 'all' | 'failed' | 'running' | 'halted' | 'completed' | 'queued' | 'archived'
export type Facet = { key: FacetKey; label: string; numbers: number[] }

const STATUS_FACET: Partial<Record<LHStatus, FacetKey>> = {
  [LHStatus.ERROR]: 'failed',
  [LHStatus.EXCEPTION]: 'failed',
  [LHStatus.RUNNING]: 'running',
  [LHStatus.STARTING]: 'running',
  [LHStatus.HALTING]: 'halted',
  [LHStatus.HALTED]: 'halted',
  [LHStatus.COMPLETED]: 'completed',
}

const LABELS: Record<FacetKey, string> = {
  all: 'All',
  failed: 'Failed',
  running: 'Running',
  halted: 'Halted',
  completed: 'Completed',
  queued: 'Queued',
  archived: 'Archived',
}

/**
 * Groups every ThreadRun number of a WfRun by what an operator filters on. It only reads the WfRun:
 * queued numbers come from `threadRunQueue` (in queue order) and archived ones are the numbers the
 * WfRun no longer holds.
 */
export const getFacets = (wfRun: WfRun): Facet[] => {
  const all = Array.from({ length: wfRun.greatestThreadrunNumber + 1 }, (_, i) => i)
  const queued = wfRun.threadRunQueue ?? []
  const held = getLoadedThreadRuns(wfRun)
    .filter(run => run.navigationState === 'Active' && !queued.includes(run.number))
    .sort((a, b) => a.number - b.number)
  const heldNumbers = new Set(held.map(run => run.number))
  const numbers: Record<FacetKey, number[]> = {
    all,
    failed: [],
    running: [],
    halted: [],
    completed: [],
    queued,
    archived: all.filter(number => !heldNumbers.has(number) && !queued.includes(number)),
  }
  held.forEach(run => numbers[STATUS_FACET[run.status] ?? 'running'].push(run.number))
  return (Object.keys(LABELS) as FacetKey[])
    .map(key => ({ key, label: LABELS[key], numbers: numbers[key] }))
    .filter(facet => facet.key === 'all' || facet.numbers.length > 0)
}

/** `[65, 66, 67, 70]` becomes `#65–67, #70`, so a long queue stays readable. */
export const formatNumberRanges = (numbers: number[], maxRanges = 3) => {
  const ranges: [number, number][] = []
  for (const number of [...numbers].sort((a, b) => a - b)) {
    const last = ranges[ranges.length - 1]
    if (last && number === last[1] + 1) last[1] = number
    else ranges.push([number, number])
  }
  const text = ranges.slice(0, maxRanges).map(([from, to]) => (from === to ? `#${from}` : `#${from}–${to}`))
  return text.join(', ') + (ranges.length > maxRanges ? ', …' : '')
}

const MAX_VALUE_LENGTH = 40
// Node outputs are stored as variables named after their node, e.g. `1-process-order-START_MULTIPLE_THREADS`.
const NODE_OUTPUT_VARIABLE = /^\d+-.+-[A-Z_]+$/

const shorten = (value: string) => (value.length > MAX_VALUE_LENGTH ? `${value.slice(0, MAX_VALUE_LENGTH)}…` : value)

/** The values a ThreadRun works on. Fan-out runs share a ThreadSpec name, so this is what tells them apart. */
export const getInputPreview = (run: NavigableThreadRun, wfRun: WfRun, variables: Variable[] = []) => {
  const entries: [string, VariableValue][] = run.inputVars
    ? Object.entries(run.inputVars)
    : variables.flatMap((variable): [string, VariableValue][] =>
        variable.value &&
        !variable.masked &&
        variable.id?.threadRunNumber === run.number &&
        variable.id.wfRunId?.id === wfRun.id?.id &&
        !NODE_OUTPUT_VARIABLE.test(variable.id.name)
          ? [[variable.id.name, variable.value]]
          : []
      )
  if (!entries.length) return undefined
  const [first] = entries
  if (entries.length === 1 && first[0] === 'INPUT') return shorten(getVariableValue(first[1]))
  return entries
    .slice(0, 2)
    .map(([name, value]) => `${name}=${shorten(getVariableValue(value))}`)
    .join(', ')
}

const formatTime = (date: Date) =>
  new Intl.DateTimeFormat('en-US', { hour: 'numeric', minute: '2-digit', second: '2-digit' }).format(date)

const origin = (run: NavigableThreadRun) => {
  if (run.type === ThreadType.FAILURE_HANDLER)
    return `Failure handler for #${run.failureBeingHandled?.threadRunNumber ?? run.parentThreadId}`
  if (run.type === ThreadType.INTERRUPT) return `Interrupt handler for #${run.parentThreadId}`
  // Children of the entrypoint are the common case; only nested children need their parent spelled out.
  if (run.parentThreadId) return `Child of #${run.parentThreadId}`
  return undefined
}

/** Why a run is in its state and where it is: queue position, failure message, or timing and current node. */
export const getRunDetail = (run: NavigableThreadRun, wfRun: WfRun) => {
  if (run.navigationState === 'Queued') {
    const position = (wfRun.threadRunQueue ?? []).indexOf(run.number)
    return position < 0
      ? 'Waiting for an active slot'
      : `Queue position ${position + 1} of ${wfRun.threadRunQueue.length}`
  }
  const start = toDate(run.startTime)
  const end = toDate(run.endTime)
  const nodeRuns = (run as NavigableThreadRun & { nodeRuns?: NodeRun[] }).nodeRuns
  const currentNode = end ? undefined : nodeRuns?.find(nodeRun => nodeRun.id?.position === run.currentNodePosition)
  return [
    origin(run),
    run.errorMessage,
    currentNode && `at ${currentNode.nodeName}`,
    start && end && `took ${formatDurationMs(end.getTime() - start.getTime())}`,
    // Fan-out runs start together, so the start time only helps when nothing more specific is known.
    start && !end && !run.errorMessage && `started ${formatTime(start)}`,
  ]
    .filter(Boolean)
    .join(' · ')
}
