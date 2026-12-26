import type { ThreadRunWithNodeRuns, WfRunResponse } from '@/app/actions/getWfRun'
import { hasEnded } from '@/app/utils'
import { formatDurationMs } from '@/app/utils/dateTime'
import { LHStatus, NodeRun, Timestamp, WaitForThreadsRun_WaitingThreadStatus } from 'littlehorse-client/proto'

export type NodeRunType = NonNullable<NodeRun['nodeType']['oneofKind']> | 'unknown'
type TimelineNodeKind = 'bar' | 'instant' | 'open' | 'none'

export type TimelineNode = {
  key: string
  nodeRun: NodeRun
  thread: ThreadRunWithNodeRuns
  type: NodeRunType
  // The NodeRun's status, or ERROR when the server stopped the run and left the failure on a halted step.
  status: LHStatus
  handled: boolean
  waiting: boolean
  kind: TimelineNodeKind
  start: number | null
  end: number | null
  duration: number | null
  live: boolean
}

export type ExecutionTimeline = {
  nodes: TimelineNode[]
  start: number | null
  end: number | null
  span: number
  live: boolean
  now: number | null
}

export type TimelineThread = {
  thread: ThreadRunWithNodeRuns
  nodes: TimelineNode[]
  start: number | null
  end: number | null
  duration: number | null
  live: boolean
  ended: boolean
}

const WAITING_TYPES = new Set<NodeRunType>([
  'externalEvent',
  'userTask',
  'sleep',
  'waitForThreads',
  'waitForChildWf',
  'waitForCondition',
])

export const isActiveStatus = (status: LHStatus) =>
  status === LHStatus.RUNNING || status === LHStatus.STARTING || status === LHStatus.HALTING

export const isFailureStatus = (status: LHStatus) => status === LHStatus.ERROR || status === LHStatus.EXCEPTION

const isHandledFailure = (nodeRun: NodeRun) =>
  nodeRun.failures.length > 0 && nodeRun.failures.every(failure => failure.wasProperlyHandled)

export const isUnhandledFailure = (node: TimelineNode) => isFailureStatus(node.status) && !node.handled

// Validate timestamps before putting them on an axis; a missing time is different from epoch zero.
export const timelineTimestamp = (timestamp?: Timestamp): number | null => {
  if (!timestamp) return null
  const seconds = Number(timestamp.seconds)
  if (
    !Number.isInteger(seconds) ||
    !Number.isInteger(timestamp.nanos) ||
    timestamp.nanos < 0 ||
    timestamp.nanos >= 1_000_000_000
  )
    return null
  const value = seconds * 1000 + timestamp.nanos / 1_000_000
  return Number.isFinite(value) && Math.abs(value) <= 8.64e15 ? value : null
}

export const buildExecutionTimeline = (wfRun: WfRunResponse['wfRun'], now: number | null): ExecutionTimeline => {
  const workflowStart = timelineTimestamp(wfRun.startTime)
  const workflowEnd = hasEnded(wfRun.status) ? timelineTimestamp(wfRun.endTime) : null
  // Status decides liveness: a rescued WfRun is RUNNING again but keeps its old endTime.
  const workflowActive = isActiveStatus(wfRun.status)
  // Never let the browser's clock fall behind what the server already recorded.
  let effectiveNow = now
  if (workflowActive && effectiveNow !== null)
    for (const thread of wfRun.threadRuns) {
      effectiveNow = Math.max(
        effectiveNow,
        workflowStart ?? -Infinity,
        timelineTimestamp(thread.startTime) ?? -Infinity,
        timelineTimestamp(thread.endTime) ?? -Infinity
      )
      for (const nodeRun of thread.nodeRuns)
        effectiveNow = Math.max(
          effectiveNow,
          timelineTimestamp(nodeRun.arrivalTime) ?? -Infinity,
          timelineTimestamp(nodeRun.endTime) ?? -Infinity
        )
    }
  const threads = new Map(wfRun.threadRuns.map(thread => [thread.number, thread]))
  const waits = new Map<number, { handler: number; arrival: number | null }>()
  for (const { nodeRuns } of wfRun.threadRuns)
    for (const { nodeType, arrivalTime } of nodeRuns)
      if (nodeType.oneofKind === 'waitForThreads')
        for (const { threadRunNumber, failureHandlerThreadRunId: handler } of nodeType.waitForThreads.threads)
          if (handler !== undefined) waits.set(threadRunNumber, { handler, arrival: timelineTimestamp(arrivalTime) })
  // The server records no end time on a failed step, but the handler starts, or the run ends, as soon as it fails.
  const failedAt = (nodeRun: NodeRun, thread: number, isLast: boolean) => {
    if (!isFailureStatus(nodeRun.status)) return null
    const handler = nodeRun.failures.find(f => f.failureHandlerThreadrunId !== undefined)?.failureHandlerThreadrunId
    if (handler !== undefined) return timelineTimestamp(threads.get(handler)?.startTime)
    if (!isLast) return null
    const wait = waits.get(thread)
    if (wait) {
      const handled = timelineTimestamp(threads.get(wait.handler)?.startTime)
      // A parent that reached its wait after the failure starts the handler on arrival, which says nothing about when.
      return handled !== null && wait.arrival !== null && handled - wait.arrival > 100 ? handled : null
    }
    return thread === 0 && isFailureStatus(wfRun.status) ? workflowEnd : null
  }
  const nodes: TimelineNode[] = []
  let earliest = workflowStart
  let latest = workflowActive ? workflowStart : (workflowEnd ?? workflowStart)
  const includeTime = (value: number | null) => {
    if (value === null) return
    earliest = earliest === null ? value : Math.min(earliest, value)
    latest = latest === null ? value : Math.max(latest, value)
  }

  for (const thread of [...wfRun.threadRuns].sort((a, b) => a.number - b.number)) {
    includeTime(timelineTimestamp(thread.startTime))
    includeTime(timelineTimestamp(thread.endTime))
    const threadActive = timelineTimestamp(thread.endTime) === null && isActiveStatus(thread.status)
    // A child's failure can also be handled where its parent waits for it.
    const handledByParent =
      thread.parentThreadId !== undefined &&
      (threads.get(thread.parentThreadId)?.handledFailedChildren.includes(thread.number) ?? false)
    const ordered = [...thread.nodeRuns].sort((a, b) => (a.id?.position ?? 0) - (b.id?.position ?? 0))
    for (const [index, nodeRun] of ordered.entries()) {
      const start = timelineTimestamp(nodeRun.arrivalTime)
      const recordedEnd =
        timelineTimestamp(nodeRun.endTime) ?? failedAt(nodeRun, thread.number, index === ordered.length - 1)
      const live = recordedEnd === null && workflowActive && threadActive && isActiveStatus(nodeRun.status)
      // Never extend a completed, failed, or halted node to the current wall clock.
      let end = recordedEnd ?? (live && effectiveNow !== null && start !== null ? Math.max(start, effectiveNow) : null)
      // The server can stamp structural nodes a few ms before their arrival; treat those as instants.
      if (start !== null && end !== null && end < start) end = start
      includeTime(start)
      includeTime(end)
      const type = nodeRun.nodeType.oneofKind ?? 'unknown'
      nodes.push({
        key: `${thread.number}:${nodeRun.id?.position ?? `missing-${index}`}`,
        nodeRun,
        thread,
        type,
        status:
          nodeRun.failures.some(f => !f.wasProperlyHandled) && !isFailureStatus(nodeRun.status)
            ? LHStatus.ERROR
            : nodeRun.status,
        handled: isHandledFailure(nodeRun) || handledByParent,
        waiting: WAITING_TYPES.has(type),
        kind: start === null ? 'none' : end === null ? 'open' : end === start ? 'instant' : 'bar',
        start,
        end,
        duration: start !== null && end !== null ? end - start : null,
        live,
      })
    }
  }

  if (workflowActive && effectiveNow !== null && earliest !== null) includeTime(Math.max(earliest, effectiveNow))
  const start = earliest
  const end = latest
  const span = start !== null && end !== null ? Math.max(1, end - start) : 1
  return { nodes, start, end, span, live: workflowActive, now: effectiveNow }
}

export const buildTimelineThreads = (wfRun: WfRunResponse['wfRun'], timeline: ExecutionTimeline): TimelineThread[] => {
  const nodesByThread = new Map<number, TimelineNode[]>()
  for (const node of timeline.nodes) {
    const nodes = nodesByThread.get(node.thread.number) ?? []
    nodes.push(node)
    nodesByThread.set(node.thread.number, nodes)
  }
  return [...wfRun.threadRuns]
    .sort((a, b) => a.number - b.number)
    .map(thread => {
      const nodes = nodesByThread.get(thread.number) ?? []
      let first: number | null = null
      let last: number | null = null
      for (const node of nodes) {
        if (node.start !== null) first = first === null ? node.start : Math.min(first, node.start)
        const reached = node.end ?? node.start
        if (reached !== null) last = last === null ? reached : Math.max(last, reached)
      }
      const start = timelineTimestamp(thread.startTime) ?? first
      const recordedEnd = timelineTimestamp(thread.endTime)
      const live = timeline.live && recordedEnd === null && isActiveStatus(thread.status)
      // A WfRun mirrors its entrypoint thread, so a finished entrypoint without an end time ends with the run.
      const mirrored = thread.number === 0 && hasEnded(wfRun.status) ? timelineTimestamp(wfRun.endTime) : null
      // Failed and halted threads often have no end time; the last step they reached is not when they ended.
      const finish = recordedEnd ?? mirrored ?? (thread.status === LHStatus.COMPLETED ? last : null)
      // The server times ends and arrivals differently, so a thread can claim to end a few ms before its own steps.
      const end = live ? timeline.now : finish !== null ? Math.max(finish, last ?? finish) : last
      const timed = live || finish !== null
      return {
        thread,
        nodes,
        start,
        end,
        duration: timed && start !== null && end !== null && end >= start ? end - start : null,
        live,
        ended: !live && finish !== null,
      }
    })
}

const TICK_STEPS_MS = [
  1, 2, 5, 10, 20, 50, 100, 200, 500, 1e3, 2e3, 5e3, 10e3, 15e3, 30e3, 60e3, 120e3, 300e3, 600e3, 900e3, 1800e3, 3600e3,
  7200e3, 10800e3, 21600e3, 43200e3, 86400e3, 172800e3, 604800e3,
]

// Elapsed-time ticks on round values, about 120px apart; live runs leave room for the "now" pill.
export const niceTicks = (span: number, domainWidth: number, live = false): number[] => {
  const maxTicks = Math.min(8, Math.max(3, Math.floor(domainWidth / 120)))
  const week = TICK_STEPS_MS[TICK_STEPS_MS.length - 1]
  const index = TICK_STEPS_MS.findIndex(s => span / s <= maxTicks)
  // Prefer one tick too many over leaving a third of the chart without a gridline.
  const fitting = index > 0 && Math.floor(span / TICK_STEPS_MS[index]) < 2 ? index - 1 : index
  const step = fitting === -1 ? week * Math.ceil(span / (maxTicks * week)) : TICK_STEPS_MS[fitting]
  const ticks: number[] = []
  for (let tick = 0; tick <= span + 1e-6; tick += step) ticks.push(tick)
  if (live) while (ticks.length > 1 && ((span - ticks[ticks.length - 1]) / span) * domainWidth < 44) ticks.pop()
  return ticks
}

export const statusLabel = (status: LHStatus) => LHStatus[status]?.toLowerCase() ?? 'unknown'

// The failure that matters: the one nothing handled, or else the first.
export const mainFailure = ({ failures }: NodeRun) => failures.findLast(f => !f.wasProperlyHandled) ?? failures[0]

export const failureMessage = (nodeRun: NodeRun, maxLength = 60) => {
  const message = nodeRun.failures.length > 1 ? mainFailure(nodeRun).message : nodeRun.errorMessage
  const line = (message ?? nodeRun.failures[0]?.message ?? statusLabel(nodeRun.status)).split('\n')[0]
  return line.length > maxLength ? `${line.slice(0, maxLength - 1)}…` : line
}

// What a live step is waiting on, read from the NodeRun payload only.
export const liveNote = (node: TimelineNode, now: number | null, userTaskDefName?: string): string | null => {
  if (!node.live) return null
  const { nodeType } = node.nodeRun
  switch (nodeType.oneofKind) {
    case 'sleep': {
      const wakes = timelineTimestamp(nodeType.sleep.maturationTime)
      if (wakes === null || now === null) return null
      return wakes > now ? `wakes in ${formatDurationMs(wakes - now)}` : 'waking'
    }
    case 'externalEvent':
      return `awaiting ${nodeType.externalEvent.externalEventDefId?.name ?? 'event'}`
    case 'waitForThreads': {
      const { threads } = nodeType.waitForThreads
      // A halted child, or a failed one whose handler is running, still holds up the wait.
      const left = threads.filter(
        ({ waitingStatus }) =>
          waitingStatus === WaitForThreadsRun_WaitingThreadStatus.THREAD_IN_PROGRESS ||
          waitingStatus === WaitForThreadsRun_WaitingThreadStatus.THREAD_HANDLING_FAILURE
      )
      return `${left.length} of ${threads.length} threads left`
    }
    case 'userTask':
      return `awaiting ${userTaskDefName ?? 'user task'}`
    case 'waitForChildWf':
      return 'awaiting child workflow'
    case 'waitForCondition':
      return 'awaiting condition'
    default:
      return null
  }
}
