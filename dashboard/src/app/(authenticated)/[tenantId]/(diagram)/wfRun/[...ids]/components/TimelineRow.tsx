import type { WorkflowDefinition } from '@/types'
import { formatDurationMs } from '@/app/utils/dateTime'
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip'
import { cn } from '@/lib/utils'
import { LHStatus } from 'littlehorse-client/proto'
import { ChevronRight } from 'lucide-react'
import { CSSProperties, forwardRef, HTMLAttributes, memo, ReactNode } from 'react'
import { WF_RUN_STATUS } from '../../../components/Sidebar/Components/StatusColor'
import {
  failureMessage,
  isFailureStatus,
  isUnhandledFailure,
  liveNote,
  statusLabel,
  type TimelineNode,
  type TimelineThread,
} from './executionTimelineData'
import { GROUP_PAGE_SIZE, THREAD_PAGE_THRESHOLD, type TimelineModel, type TimelineRow as Row } from './timelineRows'
import {
  GroupTooltip,
  StepTooltip,
  ThreadNumber,
  threadRole,
  ThreadTooltip,
  TypeIcon,
  typeLabel,
  userTaskDefName,
} from './TimelineTooltip'

export const TIMELINE_GRID = 'grid grid-cols-[clamp(240px,25%,320px)_minmax(0,1fr)]'
const ABNORMAL = new Set([LHStatus.ERROR, LHStatus.EXCEPTION, LHStatus.HALTED, LHStatus.HALTING])
// Deeper rows share an indent, so names stay readable; aria-level still carries the real depth.
const MAX_INDENT = 6
const HIT_AREA = "before:absolute before:-inset-x-1 before:-inset-y-2 before:content-['']"

type Props = {
  row: Row
  index: number
  model: TimelineModel
  spec: WorkflowDefinition
  now: number | null
  ticks: number[]
  selected: boolean
  focusable: boolean
  onActivate: (row: Row, index: number) => void
  onToggle: (row: Row) => void
  rowRef: (key: string, element: HTMLDivElement | null) => void
}

const Hint = ({ content, children }: { content: ReactNode; children: ReactNode }) => (
  <Tooltip>
    <TooltipTrigger asChild>{children}</TooltipTrigger>
    <TooltipContent side="bottom" align="start" className="pointer-events-none w-72 p-3 text-xs">
      {content}
    </TooltipContent>
  </Tooltip>
)

const Label = ({
  anchor,
  offset = 6,
  plain,
  children,
}: {
  anchor: number
  offset?: number
  plain: boolean
  children: ReactNode
}) => (
  <span
    className={cn(
      'pointer-events-none absolute top-1/2 -translate-y-1/2 truncate whitespace-nowrap rounded-sm px-1 text-xs leading-5',
      anchor >= 100 ? 'bg-transparent' : 'bg-[var(--row-bg)]',
      !plain && 'group-hover:bg-transparent'
    )}
    style={{
      left: `calc(${anchor}% + ${offset - 4}px)`,
      maxWidth: `calc(${100 - anchor}% + var(--tl-gutter) - ${offset - 4}px)`,
    }}
  >
    {children}
  </span>
)

const Duration = ({ value, live, selected }: { value: number | null; live: boolean; selected: boolean }) => (
  <span
    className={cn(
      'tabular-nums',
      live ? 'font-medium text-blue-600' : selected ? 'text-foreground' : 'text-muted-foreground'
    )}
  >
    {formatDurationMs(value)}
  </span>
)

const Note = ({ children }: { children: ReactNode }) => (
  <>
    <span className="text-muted-foreground"> · </span>
    <span className="text-blue-700/90">{children}</span>
  </>
)

type FailureMarkerProps = {
  status: LHStatus
  at: number
  compact?: boolean
  ring?: string
} & HTMLAttributes<HTMLSpanElement>

// Forwards ref and props so it can be a tooltip trigger.
const FailureMarker = forwardRef<HTMLSpanElement, FailureMarkerProps>(function FailureMarker(
  { status, at, compact = false, ring, className, style, ...rest },
  ref
) {
  const { Icon, backgroundColor, textColor } = WF_RUN_STATUS[status]
  const size = compact ? 14 : 16
  return (
    <span
      ref={ref}
      {...rest}
      className={cn(
        'absolute grid place-items-center rounded-full',
        backgroundColor,
        textColor,
        ring ? `ring-2 ring-offset-1 ${ring}` : 'ring-2 ring-[var(--row-bg)]',
        !compact && HIT_AREA,
        className
      )}
      style={{ left: `calc(${at}% - ${size / 2}px)`, top: (28 - size) / 2, width: size, height: size, ...style }}
    >
      <Icon className={compact ? 'h-2.5 w-2.5' : 'h-3 w-3'} strokeWidth={2.5} />
    </span>
  )
})

const threadNote = (thread: TimelineThread, now: number | null) => {
  if (!thread.live) return null
  const live = thread.nodes.findLast(node => node.live)
  return live ? liveNote(live, now) : null
}

const rowAriaLabel = (row: Row, model: TimelineModel, spec: WorkflowDefinition, now: number | null) => {
  const offset = (start: number | null) =>
    start !== null && model.timeline.start !== null
      ? `, started at +${formatDurationMs(start - model.timeline.start)}`
      : ''
  if (row.kind === 'more') return `Show ${row.reveal} more, ${row.hidden} hidden`
  if (row.kind === 'thread') {
    const { thread, duration, live } = row.thread
    const note = threadNote(row.thread, now)
    const role = threadRole(model, row.thread)
    return `Thread ${thread.threadSpecName} #${thread.number}, ${role[0].toLowerCase()}${role.slice(1)}, ${statusLabel(thread.status)}, ${formatDurationMs(duration)}${live ? ' so far' : ''}${note ? ', ' + note : ''}`
  }
  const { node, group, childThreads, childCount } = row
  const { nodeRun, thread } = node
  const timing =
    node.kind === 'bar'
      ? `${formatDurationMs(node.duration)}${node.live ? ' so far' : ''}`
      : node.kind === 'instant'
        ? 'instant'
        : node.kind === 'open'
          ? 'no end time'
          : 'no timestamps'
  const parts = [
    `${nodeRun.nodeName}, ${typeLabel(node.type).toLowerCase()}, ${thread.threadSpecName} #${thread.number} position ${nodeRun.id?.position ?? '?'}, ${statusLabel(node.status)}, ${timing}${offset(node.start)}`,
  ]
  if (isFailureStatus(node.status)) parts.push(failureMessage(nodeRun))
  const handler = nodeRun.failures.find(f => f.failureHandlerThreadrunId !== undefined)?.failureHandlerThreadrunId
  if (handler !== undefined)
    parts.push(
      `${node.handled ? 'handled by' : 'handler'} ${model.threads.get(handler)?.thread.threadSpecName ?? 'thread'} #${handler}`
    )
  if (group || childThreads.length < childCount) {
    parts.push(`${childCount} threads`)
    if (childThreads.length < childCount) parts.push(`${childThreads.length} shown`)
    if (group?.slowest) parts.push(`slowest ${group.live ? 'so far ' : ''}#${group.slowest.thread}`)
  }
  const note = liveNote(node, now, userTaskDefName(spec, node))
  if (note) parts.push(note)
  return parts.join(', ')
}

const StepTrack = ({
  row,
  model,
  spec,
  now,
  selected,
  plain,
}: Pick<Props, 'row' | 'model' | 'spec' | 'now' | 'selected'> & { plain: boolean }) => {
  if (row.kind !== 'step') return null
  const { node, group, expanded, childThreads, childCount } = row
  const { nodeRun } = node
  const x = (time: number) => ((time - model.timeline.start!) / model.timeline.span) * 100
  if (node.kind === 'none' || node.start === null)
    return (
      <span
        className="absolute left-0 top-1/2 -translate-y-1/2 text-xs text-muted-foreground"
        title="No timestamps recorded"
      >
        —
      </span>
    )
  const colors = WF_RUN_STATUS[node.status].timeline
  const failed = isFailureStatus(node.status)
  const ring = selected ? `ring-2 ring-offset-1 ${colors.ring}` : undefined
  const tooltip = <StepTooltip node={node} model={model} spec={spec} now={now} />
  const start = x(node.start)
  const marks: ReactNode[] = []

  if (group && !expanded && group.start !== null && group.end !== null) {
    const envelope = WF_RUN_STATUS[group.worst].timeline
    marks.push(
      <Hint
        key="group"
        content={
          <GroupTooltip node={node} group={group} loaded={childThreads.length} total={childCount} model={model} />
        }
      >
        <span
          className={cn('absolute top-[9px] h-2.5 rounded-[3px]', envelope.wait, HIT_AREA)}
          style={{ left: `${x(group.start)}%`, width: `max(3px, ${x(group.end) - x(group.start)}%)` }}
        />
      </Hint>
    )
  }

  if (node.kind === 'bar' && node.end !== null) {
    const end = x(node.end)
    marks.push(
      <Hint key="bar" content={tooltip}>
        <span
          className={cn(
            'absolute top-[7px] h-3.5 rounded-[3px]',
            node.waiting ? (selected ? colors.waitSelected : colors.wait) : colors.work,
            node.live && 'rounded-r-none',
            ring,
            HIT_AREA
          )}
          style={{ left: `${start}%`, width: `max(3px, ${end - start}%)` }}
        >
          {node.live && (
            <span className="absolute -bottom-0.5 -right-px -top-0.5 w-0.5 rounded-full bg-blue-500 motion-safe:animate-pulse" />
          )}
        </span>
      </Hint>
    )
  } else if (node.kind === 'instant' && !failed && !(group && !expanded)) {
    marks.push(
      <Hint key="instant" content={tooltip}>
        <span
          className={cn('absolute top-[10px] h-2 w-2 rotate-45 rounded-[1px]', colors.work, ring, HIT_AREA)}
          style={{ left: `calc(${start}% - 4px)` }}
        />
      </Hint>
    )
  } else if (node.kind === 'instant' && group && !expanded) {
    marks.push(
      <span
        key="spawn"
        className={cn('pointer-events-none absolute top-[10px] h-2 w-2 rotate-45 rounded-[1px]', colors.work)}
        style={{ left: `calc(${start}% - 4px)` }}
      />
    )
  }

  // Failed children sit on top of the envelope and its spawn diamond.
  if (group && !expanded && childThreads.length <= GROUP_PAGE_SIZE)
    for (const child of childThreads) {
      const thread = model.threads.get(child)!
      if (isFailureStatus(thread.thread.status) && thread.end !== null)
        marks.push(<FailureMarker key={`f${child}`} status={thread.thread.status} at={x(thread.end)} compact />)
    }

  const markerAt = x(node.end ?? node.start)
  if (failed || node.kind === 'open')
    marks.push(
      <Hint key="marker" content={tooltip}>
        <FailureMarker status={node.status} at={markerAt} ring={selected ? colors.ring : undefined} />
      </Hint>
    )

  let label: ReactNode = null
  if (failed) {
    const { handled } = node
    label = (
      <Label anchor={markerAt} offset={12} plain={plain}>
        {node.kind === 'bar' && (
          <>
            <Duration value={node.duration} live={false} selected={selected} />
            <span className="text-muted-foreground"> · </span>
          </>
        )}
        <span className={handled ? 'text-muted-foreground' : cn('font-medium', colors.text)}>
          {failureMessage(nodeRun)}
          {handled && ' · handled'}
        </span>
      </Label>
    )
  } else if (node.kind === 'open') {
    label = (
      <Label anchor={markerAt} offset={12} plain={plain}>
        <span className="text-muted-foreground">{statusLabel(node.status)}</span>
      </Label>
    )
  } else if (group && !expanded && group.start !== null && group.end !== null) {
    label = (
      <Label anchor={group.live ? 100 : x(group.end)} plain={plain}>
        <Duration value={group.end - group.start} live={group.live} selected={selected} />
        {group.slowest && (
          <>
            <span className="text-muted-foreground"> · slowest {group.live && 'so far '}</span>
            <span className="tabular-nums text-foreground/80">#{group.slowest.thread}</span>
          </>
        )}
      </Label>
    )
  } else if (node.kind === 'bar' && node.end !== null) {
    const note = liveNote(node, now, userTaskDefName(spec, node))
    label = (
      <Label anchor={node.live ? 100 : x(node.end)} plain={plain}>
        <Duration value={node.duration} live={node.live} selected={selected} />
        {note && <Note>{note}</Note>}
      </Label>
    )
  }
  return (
    <>
      {marks}
      {label}
    </>
  )
}

const ThreadTrack = ({
  row,
  model,
  now,
  selected,
  plain,
}: {
  row: Extract<Row, { kind: 'thread' }>
  model: TimelineModel
  now: number | null
  selected: boolean
  plain: boolean
}) => {
  const { thread, expanded } = row
  if (thread.start === null || thread.end === null || model.timeline.start === null)
    return (
      <span
        className="absolute left-0 top-1/2 -translate-y-1/2 text-xs text-muted-foreground"
        title="No timestamps recorded"
      >
        —
      </span>
    )
  const x = (time: number) => ((time - model.timeline.start!) / model.timeline.span) * 100
  const colors = WF_RUN_STATUS[thread.thread.status].timeline
  const left = x(thread.start)
  const right = x(thread.end)
  const note = threadNote(thread, now)
  return (
    <>
      <span
        className={cn('absolute top-1/2 h-px -translate-y-1/2', colors.rail)}
        style={{ left: `${left}%`, width: `${right - left}%` }}
      />
      <span className={cn('absolute top-[10px] h-2 w-px', colors.rail)} style={{ left: `${left}%` }} />
      {thread.ended && (
        <span className={cn('absolute top-[10px] h-2 w-px', colors.rail)} style={{ left: `calc(${right}% - 1px)` }} />
      )}
      {!expanded &&
        thread.nodes.length <= THREAD_PAGE_THRESHOLD &&
        thread.nodes.map((node: TimelineNode) => {
          if (node.start === null || node.end === null) return null
          const { status } = node
          if (isFailureStatus(status)) return <FailureMarker key={node.key} status={status} at={x(node.end)} compact />
          if (node.kind !== 'bar') return null
          const nodeColors = WF_RUN_STATUS[status].timeline
          return (
            <span
              key={node.key}
              className={cn(
                'absolute top-[9px] h-2.5 rounded-[3px]',
                node.waiting ? nodeColors.wait : nodeColors.work,
                node.live && 'rounded-r-none'
              )}
              style={{ left: `${x(node.start)}%`, width: `max(3px, ${x(node.end) - x(node.start)}%)` }}
            />
          )
        })}
      <Hint content={<ThreadTooltip thread={thread} model={model} note={note} />}>
        <span className="absolute inset-y-1" style={{ left: `${left}%`, width: `max(6px, ${right - left}%)` }} />
      </Hint>
      <Label anchor={thread.live ? 100 : right} plain={plain}>
        {thread.duration === null ? (
          <span className="text-muted-foreground">{statusLabel(thread.thread.status)}</span>
        ) : (
          <Duration value={thread.duration} live={thread.live} selected={selected} />
        )}
        {!expanded && note && <Note>{note}</Note>}
      </Label>
    </>
  )
}

export const TimelineRow = memo(function TimelineRow(props: Props) {
  const { row, index, model, spec, now, ticks, selected, focusable, onActivate, onToggle, rowRef } = props
  const live = model.timeline.live
  const tint =
    row.kind === 'step' && isUnhandledFailure(row.node) ? WF_RUN_STATUS[row.node.status].timeline.rowTint : undefined
  const plain = selected || tint !== undefined
  const indent = Math.min(row.depth, MAX_INDENT)
  const expandable = row.kind !== 'more' && row.expandable

  return (
    <div
      ref={element => rowRef(row.key, element)}
      role="treeitem"
      aria-level={row.depth + 1}
      aria-expanded={expandable ? row.expanded : undefined}
      aria-selected={row.kind === 'more' ? undefined : selected}
      aria-label={rowAriaLabel(row, model, spec, now)}
      tabIndex={focusable ? 0 : -1}
      data-row-key={row.key}
      onClick={() => onActivate(row, index)}
      className={cn(
        TIMELINE_GRID,
        'group h-7 cursor-pointer items-center outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring',
        selected
          ? 'bg-muted [--row-bg:hsl(var(--muted))]'
          : (tint ?? '[--row-bg:hsl(var(--background))] hover:bg-muted/50')
      )}
    >
      <div className="relative flex h-full min-w-0 items-center gap-1.5 pr-2" style={{ paddingLeft: 12 + indent * 12 }}>
        {Array.from({ length: indent }, (_, level) => (
          <span
            key={level}
            className="absolute inset-y-0 w-px bg-border"
            style={{ left: 12 + level * 12 + 7 }}
            aria-hidden
          />
        ))}
        {row.kind === 'more' ? (
          <span className="truncate pl-[22px] text-xs">
            <span className="font-medium text-blue-600 group-hover:underline">Show {row.reveal} more</span>
            <span className="text-muted-foreground"> · {row.hidden.toLocaleString()} hidden</span>
          </span>
        ) : (
          <>
            <span
              className={cn(
                'relative inline-flex h-4 w-4 shrink-0 items-center justify-center rounded-sm text-muted-foreground',
                expandable && 'hover:bg-accent'
              )}
              onClick={event => {
                if (!expandable) return
                event.stopPropagation()
                onToggle(row)
              }}
              aria-hidden
            >
              {expandable && (
                <ChevronRight className={cn('h-3.5 w-3.5 transition-transform', row.expanded && 'rotate-90')} />
              )}
            </span>
            <TypeIcon type={row.kind === 'thread' ? 'thread' : row.node.type} />
            {row.kind === 'thread' ? (
              <>
                <span className="truncate text-sm font-medium text-foreground" title={row.thread.thread.threadSpecName}>
                  {row.thread.thread.threadSpecName}
                </span>
                <ThreadNumber number={row.thread.thread.number} />
                {ABNORMAL.has(row.thread.thread.status) && <StatusChip status={row.thread.thread.status} />}
              </>
            ) : (
              <>
                <span
                  className={cn('truncate text-sm', selected ? 'font-medium text-foreground' : 'text-foreground/90')}
                  title={row.node.nodeRun.nodeName}
                >
                  {row.node.nodeRun.nodeName}
                </span>
                {row.node.type === 'startMultipleThreads' && <ForEachChips row={row} />}
              </>
            )}
          </>
        )}
      </div>
      <div className="relative h-full">
        {live && <span className="absolute inset-y-0 right-0 bg-muted/40" style={{ width: 'var(--tl-gutter)' }} />}
        {row.kind !== 'more' && model.timeline.start !== null && (
          <div className="absolute inset-y-0 left-3" style={{ right: 'var(--tl-gutter)' } as CSSProperties}>
            {ticks.map(tick => (
              <span
                key={tick}
                className="absolute inset-y-0 w-px bg-border/60"
                style={{ left: `${(tick / model.timeline.span) * 100}%` }}
                aria-hidden
              />
            ))}
            {live && <span className="absolute inset-y-0 left-full w-px bg-blue-500" aria-hidden />}
            {row.kind === 'thread' ? (
              <ThreadTrack row={row} model={model} now={now} selected={selected} plain={plain} />
            ) : (
              <StepTrack row={row} model={model} spec={spec} now={now} selected={selected} plain={plain} />
            )}
          </div>
        )}
      </div>
    </div>
  )
})

const StatusChip = ({ status }: { status: LHStatus }) => {
  const { Icon, backgroundColor, textColor } = WF_RUN_STATUS[status]
  return (
    <span
      className={cn('inline-flex shrink-0 items-center justify-center rounded-full p-0.5', backgroundColor, textColor)}
      title={statusLabel(status)}
    >
      <Icon className="h-3 w-3" strokeWidth={2.5} />
    </span>
  )
}

const ForEachChips = ({ row }: { row: Extract<Row, { kind: 'step' }> }) => (
  <span className="ml-auto flex shrink-0 items-center gap-1 pl-1">
    {row.group &&
      Object.entries(row.group.counts)
        .filter(([status]) => ABNORMAL.has(Number(status)))
        .map(([status, count]) => {
          const { Icon, backgroundColor, textColor } = WF_RUN_STATUS[Number(status) as LHStatus]
          return (
            <span
              key={status}
              className={cn(
                'inline-flex items-center gap-0.5 rounded-full py-px pl-1 pr-1.5 text-[11px] font-medium tabular-nums leading-4',
                backgroundColor,
                textColor
              )}
              title={`${count} ${statusLabel(Number(status) as LHStatus)}`}
            >
              <Icon className="h-3 w-3" />
              {count}
            </span>
          )
        })}
    <ThreadNumber number={row.childCount} prefix="×" />
  </span>
)
