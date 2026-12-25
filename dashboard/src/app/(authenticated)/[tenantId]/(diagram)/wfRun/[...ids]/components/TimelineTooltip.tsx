import type { WorkflowDefinition } from '@/types'
import { formatDurationMs } from '@/app/utils/dateTime'
import { cn } from '@/lib/utils'
import { LHStatus, ThreadType } from 'littlehorse-client/proto'
import {
  CircleArrowOutUpRight,
  CircleDot,
  CircleEqual,
  Clock,
  Ellipsis,
  MailOpen,
  Merge,
  Play,
  Settings,
  Spool,
  Square,
  TrendingUpDown,
  User,
  Workflow,
} from 'lucide-react'
import { ReactNode } from 'react'
import { WF_RUN_STATUS } from '../../../components/Sidebar/Components/StatusColor'
import {
  failureMessage,
  isFailureStatus,
  liveNote,
  mainFailure,
  statusLabel,
  timelineTimestamp,
  type NodeRunType,
  type TimelineNode,
  type TimelineThread,
} from './executionTimelineData'
import type { TimelineGroup, TimelineModel } from './timelineRows'

const TYPE_ICONS: Partial<Record<NodeRunType, typeof Settings>> = {
  task: Settings,
  userTask: User,
  externalEvent: MailOpen,
  sleep: Clock,
  waitForThreads: Merge,
  startThread: TrendingUpDown,
  startMultipleThreads: TrendingUpDown,
  runChildWf: Workflow,
  waitForChildWf: Workflow,
  waitForCondition: CircleEqual,
  throwEvent: CircleArrowOutUpRight,
  entrypoint: Play,
  exit: Square,
}

const TYPE_LABELS: Record<NodeRunType, string> = {
  task: 'Task',
  userTask: 'User task',
  externalEvent: 'Wait for event',
  sleep: 'Sleep',
  waitForThreads: 'Wait for threads',
  startThread: 'Start thread',
  startMultipleThreads: 'For each',
  runChildWf: 'Child workflow',
  waitForChildWf: 'Wait for child workflow',
  waitForCondition: 'Wait for condition',
  throwEvent: 'Throw event',
  entrypoint: 'Entrypoint',
  exit: 'Exit',
  unknown: 'Step',
}
export const typeLabel = (type: NodeRunType) => TYPE_LABELS[type]

export const TypeIcon = ({ type }: { type: NodeRunType | 'thread' }) => {
  const Icon = type === 'thread' ? Spool : (TYPE_ICONS[type] ?? CircleDot)
  return (
    <span
      className="relative inline-flex h-4 w-4 shrink-0 items-center justify-center text-muted-foreground"
      aria-hidden
    >
      <Icon className={cn('h-3.5 w-3.5', type === 'waitForThreads' && 'rotate-90')} strokeWidth={1.75} />
      {type === 'startMultipleThreads' && (
        <span className="absolute -bottom-[3px] -right-[3px] rounded-full bg-[var(--row-bg,hsl(var(--background)))] leading-none">
          <Ellipsis className="h-2 w-2" strokeWidth={3} />
        </span>
      )}
    </span>
  )
}

export const ThreadNumber = ({ number, prefix = '#' }: { number: number; prefix?: string }) => (
  <span className="shrink-0 rounded bg-muted px-1.5 py-px font-mono text-[11px] tabular-nums leading-4 text-muted-foreground">
    {prefix}
    {number}
  </span>
)

const StatusPill = ({ status, count }: { status: LHStatus; count?: number }) => {
  const { Icon, backgroundColor, textColor } = WF_RUN_STATUS[status]
  return (
    <span
      className={cn(
        'inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[11px] font-medium capitalize',
        backgroundColor,
        textColor
      )}
    >
      <Icon className="h-3 w-3" />
      {count ?? statusLabel(status)}
    </span>
  )
}

export const userTaskDefName = (spec: WorkflowDefinition, node: TimelineNode) => {
  const specNode = spec.threadSpecs[node.thread.threadSpecName]?.nodes[node.nodeRun.nodeName]?.node
  return specNode?.oneofKind === 'userTask' ? specNode.userTask.userTaskDefName : undefined
}

const clock = (time: number, origin: number | null) => {
  const date = new Date(time)
  const sameDay = origin !== null && new Date(origin).toDateString() === date.toDateString()
  const text = date.toLocaleTimeString(undefined, {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    fractionalSecondDigits: 3,
    hour12: false,
  } as Intl.DateTimeFormatOptions)
  return sameDay ? text : `${date.toLocaleDateString()} ${text}`
}

const Time = ({ time, model }: { time: number; model: TimelineModel }) => (
  <>
    <span className="tabular-nums">{clock(time, model.timeline.start)}</span>
    {model.timeline.start !== null && (
      <span className="ml-1 tabular-nums text-muted-foreground">+{formatDurationMs(time - model.timeline.start)}</span>
    )}
  </>
)

const Details = ({ items }: { items: [string, ReactNode][] }) => (
  <dl className="mt-2.5 grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 border-t pt-2.5">
    {items.map(([term, value]) => (
      <div key={term} className="contents">
        <dt className="text-muted-foreground">{term}</dt>
        <dd className="min-w-0 break-words">{value}</dd>
      </div>
    ))}
  </dl>
)

const Title = ({ icon, children }: { icon: ReactNode; children: ReactNode }) => (
  <div className="flex min-w-0 items-center gap-1.5">
    {icon}
    <span className="truncate text-sm font-medium">{children}</span>
  </div>
)

const SpanValue = ({ duration, live, model }: { duration: number | null; live: boolean; model: TimelineModel }) => (
  <>
    <span className="font-medium tabular-nums">{formatDurationMs(duration)}</span>
    {live && <span className="ml-1 text-blue-600">so far</span>}
    {duration !== null && (
      <span className="ml-1 text-muted-foreground">· {Math.round((duration / model.timeline.span) * 100)}% of run</span>
    )}
  </>
)

export const StepTooltip = ({
  node,
  model,
  spec,
  now,
}: {
  node: TimelineNode
  model: TimelineModel
  spec: WorkflowDefinition
  now: number | null
}) => {
  const { nodeRun, thread } = node
  const { nodeType } = nodeRun
  const items: [string, ReactNode][] = []
  items.push([
    'Duration',
    node.kind === 'bar' ? (
      <SpanValue duration={node.duration} live={node.live} model={model} />
    ) : node.kind === 'instant' ? (
      'Instant'
    ) : node.kind === 'open' ? (
      'No end time recorded'
    ) : (
      'No timestamps recorded'
    ),
  ])
  if (nodeType.oneofKind === 'externalEvent')
    items.push([
      'Event',
      <span key="event" className="font-mono">
        {nodeType.externalEvent.externalEventDefId?.name}
        {nodeType.externalEvent.timedOut && <span className="text-muted-foreground"> · timed out</span>}
      </span>,
    ])
  if (nodeType.oneofKind === 'sleep') {
    const wakes = timelineTimestamp(nodeType.sleep.maturationTime)
    if (wakes !== null)
      items.push([node.live ? 'Wakes at' : 'Slept until', <Time key="wakes" time={wakes} model={model} />])
  }
  if (nodeType.oneofKind === 'waitForThreads' && nodeType.waitForThreads.threads.length > 0)
    items.push([
      'Threads',
      nodeType.waitForThreads.threads.length > 20
        ? nodeType.waitForThreads.threads.length
        : nodeType.waitForThreads.threads.map(t => `#${t.threadRunNumber}`).join(' '),
    ])
  if (nodeType.oneofKind === 'runChildWf' || nodeType.oneofKind === 'waitForChildWf') {
    const payload = nodeType.oneofKind === 'runChildWf' ? nodeType.runChildWf : nodeType.waitForChildWf
    if (payload.childWfRunId) items.push(['Child workflow', payload.childWfRunId.id])
  }
  const userTask = userTaskDefName(spec, node)
  if (userTask) items.push(['User task', userTask])
  if (node.start !== null) items.push(['Started', <Time key="started" time={node.start} model={model} />])
  if (node.end !== null && !node.live && node.kind === 'bar')
    items.push([isFailureStatus(node.status) ? 'Failed' : 'Ended', <Time key="ended" time={node.end} model={model} />])
  const note = liveNote(node, now, userTask)
  if (note)
    items.push([
      'Now',
      <span key="now" className="text-blue-700">
        {note}
      </span>,
    ])
  const failure = mainFailure(nodeRun)
  if (failure || nodeRun.errorMessage) {
    items.push([
      'Failure',
      <span key="failure">
        {failure && <span className="block font-mono">{failure.failureName}</span>}
        <span className={node.handled ? 'text-muted-foreground' : WF_RUN_STATUS[node.status].timeline.text}>
          {failureMessage(nodeRun, 300)}
        </span>
      </span>,
    ])
  }
  const handler = nodeRun.failures.find(f => f.failureHandlerThreadrunId !== undefined)?.failureHandlerThreadrunId
  const handlerThread = handler !== undefined ? model.threads.get(handler) : undefined
  if (handlerThread)
    items.push([
      node.handled ? 'Handled by' : 'Handler',
      <span key="handler" className="inline-flex items-center gap-1.5">
        {handlerThread.thread.threadSpecName}
        <ThreadNumber number={handler!} />
      </span>,
    ])

  return (
    <>
      <Title icon={<TypeIcon type={node.type} />}>{nodeRun.nodeName}</Title>
      <div className="mt-1.5 flex flex-wrap items-center gap-1.5 text-muted-foreground">
        <StatusPill status={node.status} />
        <span>
          {typeLabel(node.type)} · {thread.threadSpecName} #{thread.number} · position {nodeRun.id?.position ?? '?'}
        </span>
      </div>
      <Details items={items} />
    </>
  )
}

export const threadRole = (model: TimelineModel, timelineThread: TimelineThread) => {
  const { thread } = timelineThread
  if (thread.number === 0) return 'Entrypoint thread'
  if (thread.type === ThreadType.INTERRUPT || thread.interruptTriggerId) return 'Interrupt handler'
  const anchor = model.anchors.get(thread.number)
  const anchorNode = anchor ? model.nodes.get(anchor) : undefined
  const handled = thread.failureBeingHandled
  const failedStep = handled
    ? model.nodes.get(`${handled.threadRunNumber}:${handled.nodeRunPosition}`)
    : anchorNode?.nodeRun.failures.some(f => f.failureHandlerThreadrunId === thread.number)
      ? anchorNode
      : undefined
  if (failedStep) return `Failure handler for ${failedStep.nodeRun.nodeName}`
  if (thread.type === ThreadType.FAILURE_HANDLER)
    return thread.parentThreadId === undefined ? 'Failure handler' : `Failure handler for #${thread.parentThreadId}`
  return anchorNode ? `Started by ${anchorNode.nodeRun.nodeName}` : 'Child thread'
}

export const ThreadTooltip = ({
  thread,
  model,
  note,
}: {
  thread: TimelineThread
  model: TimelineModel
  note: string | null
}) => {
  const span =
    thread.duration === null ? (
      'No end time recorded'
    ) : (
      <SpanValue key="span" duration={thread.duration} live={thread.live} model={model} />
    )
  const items: [string, ReactNode][] = [['Span', span]]
  if (thread.start !== null) items.push(['Started', <Time key="started" time={thread.start} model={model} />])
  if (thread.end !== null && thread.ended) items.push(['Ended', <Time key="ended" time={thread.end} model={model} />])
  items.push(['Steps', thread.nodes.length.toLocaleString()])
  if (note)
    items.push([
      'Now',
      <span key="now" className="text-blue-700">
        {note}
      </span>,
    ])
  return (
    <>
      <Title icon={<TypeIcon type="thread" />}>
        <span className="inline-flex items-center gap-1.5">
          {thread.thread.threadSpecName}
          <ThreadNumber number={thread.thread.number} />
        </span>
      </Title>
      <div className="mt-1.5 flex flex-wrap items-center gap-1.5 text-muted-foreground">
        <StatusPill status={thread.thread.status} />
        <span>{threadRole(model, thread)}</span>
      </div>
      <Details items={items} />
    </>
  )
}

export const GroupTooltip = ({
  node,
  group,
  loaded,
  total,
  model,
}: {
  node: TimelineNode
  group: TimelineGroup
  loaded: number
  total: number
  model: TimelineModel
}) => {
  const threadDuration = (entry?: { thread: number; duration: number }) =>
    entry && (
      <span className="tabular-nums">
        {formatDurationMs(entry.duration)} <span className="text-muted-foreground">#{entry.thread}</span>
      </span>
    )
  const span = group.start !== null && group.end !== null ? group.end - group.start : null
  return (
    <>
      <Title icon={<TypeIcon type={node.type} />}>
        <span className="inline-flex items-center gap-1.5">
          {node.nodeRun.nodeName}
          <ThreadNumber number={total} prefix="×" />
        </span>
      </Title>
      <div className="mt-1.5 flex flex-wrap items-center gap-1.5 text-muted-foreground">
        {Object.entries(group.counts).map(([status, count]) => (
          <StatusPill key={status} status={Number(status) as LHStatus} count={count} />
        ))}
        <span>{group.spec} threads</span>
      </div>
      <Details
        items={[
          ...(loaded < total
            ? [['Shown', `${loaded} of ${total} threads`] satisfies [string, ReactNode]]
            : ([
                ['Fastest', threadDuration(group.fastest) ?? '—'],
                ['Median', threadDuration(group.median) ?? '—'],
                [
                  group.live ? 'Slowest so far' : 'Slowest',
                  <span key="slowest" className="font-medium">
                    {threadDuration(group.slowest) ?? '—'}
                  </span>,
                ],
              ] satisfies [string, ReactNode][])),
          ['Span', <SpanValue key="span" duration={span} live={group.live} model={model} />],
        ]}
      />
    </>
  )
}
