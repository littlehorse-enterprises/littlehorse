import type { WfRunResponse } from '@/app/actions/getWfRun'
import { LHStatus } from 'littlehorse-client/proto'
import {
  buildExecutionTimeline,
  buildTimelineThreads,
  isFailureStatus,
  isUnhandledFailure,
  type NodeRunType,
  type ExecutionTimeline,
  type TimelineNode,
  type TimelineThread,
} from './executionTimelineData'

const GROUP_MIN_CHILDREN = 6
export const GROUP_PAGE_SIZE = 50
export const THREAD_PAGE_THRESHOLD = 200
const THREAD_HEAD = 100
const THREAD_TAIL = 100
const THREAD_PAGE = 200

const SEVERITY = [
  LHStatus.EXCEPTION,
  LHStatus.ERROR,
  LHStatus.HALTED,
  LHStatus.HALTING,
  LHStatus.RUNNING,
  LHStatus.STARTING,
  LHStatus.COMPLETED,
]
const HIDDEN_TYPES = new Set<NodeRunType>(['entrypoint', 'exit'])

type ThreadDuration = { thread: number; duration: number }

export type TimelineGroup = {
  spec: string
  counts: Partial<Record<LHStatus, number>>
  worst: LHStatus
  start: number | null
  end: number | null
  live: boolean
  // Over the finished threads; left out when some threads are missing, since those are often the fastest.
  fastest?: ThreadDuration
  median?: ThreadDuration
  slowest?: ThreadDuration
}

export type TimelineModel = {
  timeline: ExecutionTimeline
  threads: Map<number, TimelineThread>
  nodes: Map<string, TimelineNode>
  // NodeRun key -> child thread numbers it started or that handle its failure, ascending.
  children: Map<string, number[]>
  anchors: Map<number, string>
  orphans: number[]
  missingThreads: number
  failureCount: number
}

export type TimelineRow =
  | {
      kind: 'thread'
      key: string
      depth: number
      parentKey: string | null
      thread: TimelineThread
      expandable: boolean
      expanded: boolean
    }
  | {
      kind: 'step'
      key: string
      depth: number
      parentKey: string
      node: TimelineNode
      childThreads: number[]
      // Threads the step started, including archived and queued ones that are not in childThreads.
      childCount: number
      group: TimelineGroup | null
      expandable: boolean
      expanded: boolean
    }
  | { kind: 'more'; key: string; depth: number; parentKey: string; reveal: number; hidden: number }

export type TimelineRowState = {
  expanded: Record<string, boolean>
  pages: Record<string, number>
  failuresOnly: boolean
  search: string
  selectedKey: string | null
}

export const threadKey = (number: number) => `t:${number}`

export const isStructural = (node: TimelineNode) => HIDDEN_TYPES.has(node.type) && !isFailureStatus(node.status)

const visibleSteps = (model: TimelineModel, thread: TimelineThread, selectedKey: string | null) =>
  thread.nodes.filter(
    node => !isStructural(node) || (model.children.get(node.key)?.length ?? 0) > 0 || node.key === selectedKey
  )

// The extra page of a long thread that puts the step at `index` on screen (0 when it is already shown).
const pageFor = (index: number, length: number) =>
  length > THREAD_PAGE_THRESHOLD && index >= THREAD_HEAD && index < length - THREAD_TAIL
    ? Math.ceil((index - THREAD_HEAD + 1) / THREAD_PAGE)
    : 0

export const buildTimelineModel = (wfRun: WfRunResponse['wfRun'], now: number | null): TimelineModel => {
  const timeline = buildExecutionTimeline(wfRun, now)
  const threads = new Map(buildTimelineThreads(wfRun, timeline).map(t => [t.thread.number, t]))
  const nodes = new Map(timeline.nodes.map(node => [node.key, node]))
  const children = new Map<string, number[]>()
  const anchors = new Map<number, string>()
  const link = (nodeKey: string, child: number | undefined) => {
    const parent = nodes.get(nodeKey)?.thread.number
    // Children always have later thread numbers. Keep the tree acyclic even for incomplete data.
    if (child === undefined || parent === undefined || child <= parent || !threads.has(child) || anchors.has(child))
      return
    anchors.set(child, nodeKey)
    const siblings = children.get(nodeKey)
    if (siblings) siblings.push(child)
    else children.set(nodeKey, [child])
  }

  for (const node of timeline.nodes) {
    const { nodeType, failures } = node.nodeRun
    if (nodeType.oneofKind === 'startMultipleThreads')
      nodeType.startMultipleThreads.childThreadIds.forEach(id => link(node.key, id))
    if (nodeType.oneofKind === 'startThread') link(node.key, nodeType.startThread.childThreadId)
    failures.forEach(failure => link(node.key, failure.failureHandlerThreadrunId))
    if (nodeType.oneofKind === 'waitForThreads')
      nodeType.waitForThreads.threads.forEach(thread => link(node.key, thread.failureHandlerThreadRunId))
  }
  for (const { thread } of threads.values()) {
    const handled = thread.failureBeingHandled
    if (handled) link(`${handled.threadRunNumber}:${handled.nodeRunPosition}`, thread.number)
  }
  const orphans: number[] = []
  for (const { thread, start } of threads.values()) {
    if (thread.number === 0 || anchors.has(thread.number)) continue
    // Interrupt handlers and anything else: hang it on the parent's last step that began before it.
    const parent = threads.get(thread.parentThreadId ?? 0)
    const candidate = parent?.nodes.findLast(
      node => !isStructural(node) && node.start !== null && (start === null || node.start <= start)
    )
    if (candidate) link(candidate.key, thread.number)
    if (!anchors.has(thread.number)) orphans.push(thread.number)
  }
  children.forEach(list => list.sort((a, b) => a - b))

  return {
    timeline,
    threads,
    nodes,
    children,
    anchors,
    orphans,
    missingThreads:
      wfRun.threadRuns.length === 0 && wfRun.status === LHStatus.STARTING
        ? 0
        : Math.max(0, wfRun.greatestThreadrunNumber + 1 - wfRun.threadRuns.length),
    failureCount: timeline.nodes.filter(node => isFailureStatus(node.status)).length,
  }
}

const summarizeGroup = (model: TimelineModel, threadNumbers: number[], childCount: number): TimelineGroup => {
  const counts: Partial<Record<LHStatus, number>> = {}
  const durations: ThreadDuration[] = []
  let start: number | null = null
  let end: number | null = null
  let live = false
  for (const number of threadNumbers) {
    const thread = model.threads.get(number)!
    counts[thread.thread.status] = (counts[thread.thread.status] ?? 0) + 1
    if (thread.start !== null) start = start === null ? thread.start : Math.min(start, thread.start)
    if (thread.end !== null) end = end === null ? thread.end : Math.max(end, thread.end)
    live ||= thread.live
    if (thread.duration !== null) durations.push({ thread: number, duration: thread.duration })
  }
  const complete = threadNumbers.length === childCount
  const sorted = durations
    .filter(({ thread }) => complete && !model.threads.get(thread)!.live)
    .sort((a, b) => a.duration - b.duration || a.thread - b.thread)
  return {
    spec: model.threads.get(threadNumbers[0])?.thread.threadSpecName ?? '',
    counts,
    worst: SEVERITY.find(status => counts[status]) ?? LHStatus.COMPLETED,
    start,
    end,
    live,
    fastest: sorted[0],
    median: sorted[Math.floor(sorted.length / 2)],
    // The strictly greatest wins, so ties keep the lower thread number.
    slowest: complete
      ? durations.reduce<ThreadDuration | undefined>((a, b) => (!a || b.duration > a.duration ? b : a), undefined)
      : undefined,
  }
}

// Row keys that must be open, and pages that must be loaded, for a row to be on screen.
const reveal = (model: TimelineModel, from: number | undefined, nodeKey: string | null) => {
  const expand: string[] = []
  const pages: Record<string, number> = {}
  let thread = from
  let target = nodeKey
  while (thread !== undefined) {
    const key = threadKey(thread)
    if (target !== null) {
      expand.push(key)
      const steps = visibleSteps(model, model.threads.get(thread)!, nodeKey)
      const page = pageFor(
        steps.findIndex(node => node.key === target),
        steps.length
      )
      if (page > 0) pages[key] = page
    }
    const anchor = model.anchors.get(thread)
    if (anchor === undefined) break
    const siblings = model.children.get(anchor) ?? []
    expand.push(anchor)
    const page = Math.floor(siblings.indexOf(thread) / GROUP_PAGE_SIZE)
    if (page > 0) pages[anchor] = page
    target = anchor
    thread = model.nodes.get(anchor)?.thread.number
  }
  return { expand, pages }
}

export const revealNode = (model: TimelineModel, nodeKey: string) =>
  reveal(model, model.nodes.get(nodeKey)?.thread.number, nodeKey)

export const revealThread = (model: TimelineModel, number: number) =>
  reveal(model, model.threads.has(number) ? number : undefined, null)

export const buildTimelineRows = (model: TimelineModel, state: TimelineRowState): TimelineRow[] => {
  const rows: TimelineRow[] = []
  const query = state.search.trim().toLowerCase()
  const filtering = state.failuresOnly || query !== ''
  const childrenOf = (node: TimelineNode) => model.children.get(node.key) ?? []
  const stepsOf = (thread: TimelineThread) => visibleSteps(model, thread, state.selectedKey)

  const threadMatches = (number: number) => {
    const { thread } = model.threads.get(number)!
    return (
      (!state.failuresOnly || isFailureStatus(thread.status)) &&
      (!query || `${thread.threadSpecName} #${thread.number}`.toLowerCase().includes(query))
    )
  }
  const nodeMatches = ({ nodeRun, status, thread }: TimelineNode) =>
    (!state.failuresOnly || isFailureStatus(status)) &&
    (!query || `${nodeRun.nodeName} ${thread.threadSpecName} #${thread.number}`.toLowerCase().includes(query))

  const memo = <T>(compute: (number: number) => T) => {
    const cache = new Map<number, T>()
    return (number: number): T => {
      if (!cache.has(number)) cache.set(number, compute(number))
      return cache.get(number)!
    }
  }
  const containsMatch: (number: number) => boolean = memo(number =>
    stepsOf(model.threads.get(number)!).some(
      node => nodeMatches(node) || childrenOf(node).some(child => threadMatches(child) || containsMatch(child))
    )
  )
  const containsUnhandled: (number: number) => boolean = memo(number =>
    model.threads.get(number)!.nodes.some(node => isUnhandledFailure(node) || childrenOf(node).some(containsUnhandled))
  )
  const isOpen = (key: string, fallback: boolean) => state.expanded[key] ?? fallback

  // While filtering, the tree is a fixed view of the matches: matched rows stay open and cannot be toggled.
  const addThread = (number: number, depth: number, parentKey: string | null, filtered: boolean) => {
    const timelineThread = model.threads.get(number)!
    const holdsMatch = filtered && containsMatch(number)
    if (filtered && !holdsMatch && !threadMatches(number)) return
    const key = threadKey(number)
    const steps = stepsOf(timelineThread)
    const status = timelineThread.thread.status
    const expanded = filtered
      ? holdsMatch
      : isOpen(key, number === 0 || isFailureStatus(status) || containsUnhandled(number))
    rows.push({
      kind: 'thread',
      key,
      depth,
      parentKey,
      thread: timelineThread,
      expandable: !filtered && steps.length > 0,
      expanded,
    })
    if (expanded) addSteps(key, steps, depth + 1, filtered)
  }

  const addSteps = (parentKey: string, steps: TimelineNode[], depth: number, filtered: boolean) => {
    const list = filtered
      ? steps.filter(node => nodeMatches(node) || childrenOf(node).some(c => threadMatches(c) || containsMatch(c)))
      : steps
    if (list.length <= THREAD_PAGE_THRESHOLD) return list.forEach(node => addStep(node, depth, parentKey, filtered))
    // Long loops: keep the start and the live frontier on screen, reveal the middle on demand.
    const head = Math.min(list.length - THREAD_TAIL, THREAD_HEAD + THREAD_PAGE * (state.pages[parentKey] ?? 0))
    list.slice(0, head).forEach(node => addStep(node, depth, parentKey, filtered))
    const hidden = list.length - THREAD_TAIL - head
    if (hidden > 0)
      rows.push({
        kind: 'more',
        key: `${parentKey}:more`,
        depth,
        parentKey,
        reveal: Math.min(THREAD_PAGE, hidden),
        hidden,
      })
    list.slice(list.length - THREAD_TAIL).forEach(node => addStep(node, depth, parentKey, filtered))
  }

  const addStep = (node: TimelineNode, depth: number, parentKey: string, filtered: boolean) => {
    const all = childrenOf(node)
    const kids = filtered ? all.filter(c => threadMatches(c) || containsMatch(c)) : all
    const { nodeType } = node.nodeRun
    const childCount =
      nodeType.oneofKind === 'startMultipleThreads'
        ? Math.max(all.length, nodeType.startMultipleThreads.childThreadIds.length)
        : all.length
    const group = all.length >= GROUP_MIN_CHILDREN ? summarizeGroup(model, all, childCount) : null
    const expanded = filtered ? kids.length > 0 : isOpen(node.key, all.length > 0 && !group)
    rows.push({
      kind: 'step',
      key: node.key,
      depth,
      parentKey,
      node,
      childThreads: all,
      childCount,
      group,
      expandable: !filtered && all.length > 0,
      expanded,
    })
    // Pull failures and halted children out of a collapsed group, but page them too.
    const visible = expanded
      ? kids
      : group && !filtered
        ? all.filter(child => {
            const status = model.threads.get(child)!.thread.status
            return isFailureStatus(status) || status === LHStatus.HALTED
          })
        : []
    const shown = visible.slice(0, GROUP_PAGE_SIZE * (1 + (state.pages[node.key] ?? 0)))
    shown.forEach(child => addThread(child, depth + 1, node.key, filtered))
    const hidden = visible.length - shown.length
    if (hidden > 0)
      rows.push({
        kind: 'more',
        key: `${node.key}:more`,
        depth: depth + 1,
        parentKey: node.key,
        reveal: Math.min(GROUP_PAGE_SIZE, hidden),
        hidden,
      })
  }

  if (model.threads.has(0)) addThread(0, 0, null, filtering)
  model.orphans.forEach(number => addThread(number, 0, null, filtering))
  return rows
}
