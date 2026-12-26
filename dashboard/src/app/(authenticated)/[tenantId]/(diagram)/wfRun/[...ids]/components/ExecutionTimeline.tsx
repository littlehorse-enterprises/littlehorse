'use client'

import type { ThreadType } from '@/app/(authenticated)/[tenantId]/(diagram)/context'
import { replaceSearchParams } from '@/app/(authenticated)/[tenantId]/(diagram)/hooks/replaceSearchParams'
import type { WfRunResponse } from '@/app/actions/getWfRun'
import { useNow } from '@/app/hooks/useNow'
import type { WorkflowDefinition } from '@/types'
import { formatDurationMs, utcToLocalDateTime } from '@/app/utils/dateTime'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '@/components/ui/tooltip'
import { cn } from '@/lib/utils'
import { LHStatus } from 'littlehorse-client/proto'
import { ListFilter, Search, X } from 'lucide-react'
import { useSearchParams } from 'next/navigation'
import { CSSProperties, KeyboardEvent, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { isActiveStatus, niceTicks, type TimelineNode } from './executionTimelineData'
import { TimelineLegend } from './TimelineLegend'
import { TIMELINE_GRID, TimelineRow } from './TimelineRow'
import {
  buildTimelineModel,
  buildTimelineRows,
  isStructural,
  revealNode,
  revealThread,
  threadKey,
  type TimelineModel,
  type TimelineRow as Row,
} from './timelineRows'
import { TimelineSidebar } from './TimelineSidebar'

const SEARCH_THRESHOLD = 50

type Props = {
  wfRun: WfRunResponse['wfRun']
  wfSpec: WorkflowDefinition
  onShowInDiagram?: () => void
  onSelectThread?: (thread: ThreadType) => void
}

type Reveal = { expand: string[]; pages: Record<string, number> }

const plural = (count: number, word: string) => `${count.toLocaleString()} ${word}${count === 1 ? '' : 's'}`

// The URL's threadRunNumber / node / nodeRunPosition is the selection, shared with the diagram.
const resolveSelection = (model: TimelineModel, params: URLSearchParams): TimelineNode | undefined => {
  const name = params.get('node')
  const thread = model.threads.get(Number(params.get('threadRunNumber') ?? 0))
  if (name === null || !thread) return undefined
  const position = params.get('nodeRunPosition')
  if (position === null) return thread.nodes.findLast(node => node.nodeRun.nodeName === name)
  const node = model.nodes.get(`${thread.thread.number}:${position}`)
  return node?.nodeRun.nodeName === name ? node : undefined
}

export const ExecutionTimeline = ({ wfRun, wfSpec, onSelectThread, onShowInDiagram }: Props) => {
  const now = useNow(isActiveStatus(wfRun.status))
  const model = useMemo(() => buildTimelineModel(wfRun, now), [wfRun, now])
  const live = model.timeline.live
  const searchParams = useSearchParams()
  const selected = useMemo(() => resolveSelection(model, searchParams), [model, searchParams])
  const selectedThread = Number(searchParams.get('threadRunNumber') ?? NaN)
  const selectedKey = selected?.key ?? (model.threads.has(selectedThread) ? threadKey(selectedThread) : null)
  // Only a hidden structural step needs the row list rebuilt when it is selected.
  const pinnedKey = selected && isStructural(selected) ? selected.key : null

  const [expanded, setExpanded] = useState<Record<string, boolean>>({})
  const [pages, setPages] = useState<Record<string, number>>({})
  const [failuresOnly, setFailuresOnly] = useState(false)
  const [search, setSearch] = useState('')
  const [searchOpen, setSearchOpen] = useState(false)
  const [focusKey, setFocusKey] = useState<string | null>(null)
  const [trackWidth, setTrackWidth] = useState<number | null>(null)
  const nodeRunCount = model.timeline.nodes.length
  const hasNodes = nodeRunCount > 0
  const rowElements = useRef(new Map<string, HTMLDivElement>())
  const trackRef = useRef<HTMLDivElement>(null)
  const scrollerRef = useRef<HTMLDivElement>(null)
  const pendingScroll = useRef<string | null>(null)
  const selectedHere = useRef(false)
  const searchButtonRef = useRef<HTMLButtonElement>(null)
  const pendingFocus = useRef<number | null>(null)
  const modelRef = useRef(model)
  modelRef.current = model
  const selectedKeyRef = useRef(selectedKey)
  selectedKeyRef.current = selectedKey

  const applyReveal = useCallback(({ expand, pages: needed }: Reveal) => {
    setExpanded(previous =>
      expand.every(key => previous[key]) ? previous : { ...previous, ...Object.fromEntries(expand.map(k => [k, true])) }
    )
    setPages(previous => {
      if (Object.entries(needed).every(([key, page]) => (previous[key] ?? 0) >= page)) return previous
      const next = { ...previous }
      for (const [key, page] of Object.entries(needed)) next[key] = Math.max(next[key] ?? 0, page)
      return next
    })
  }, [])

  // Open the ancestors of a newly selected row once; the user's own toggles win afterwards.
  useEffect(() => {
    if (!selectedKey) return
    // A selection made in the diagram may be far down the list; one made here is already in view.
    if (!selectedHere.current) {
      applyReveal(selected ? revealNode(modelRef.current, selectedKey) : revealThread(modelRef.current, selectedThread))
      pendingScroll.current = selectedKey
    }
    selectedHere.current = false
  }, [selectedKey, applyReveal])

  useLayoutEffect(() => {
    const track = trackRef.current
    if (!track) return
    const observer = new ResizeObserver(([entry]) => setTrackWidth(Math.round(entry.contentRect.width)))
    observer.observe(track)
    return () => observer.disconnect()
  }, [hasNodes])

  const rows = useMemo(
    () => buildTimelineRows(model, { expanded, pages, failuresOnly, search, selectedKey: pinnedKey }),
    [model, expanded, pages, failuresOnly, search, pinnedKey]
  )

  // Scrolls only the timeline's own list, so selecting in the diagram never moves the page.
  useEffect(() => {
    const key = pendingScroll.current
    const scroller = scrollerRef.current
    const row = key ? rowElements.current.get(key) : undefined
    if (!scroller || !row) return
    pendingScroll.current = null
    const top = row.getBoundingClientRect().top - scroller.getBoundingClientRect().top + scroller.scrollTop
    const axisHeight = 32
    if (top - axisHeight < scroller.scrollTop || top + row.offsetHeight > scroller.scrollTop + scroller.clientHeight) {
      scroller.scrollTop = Math.max(0, top - (scroller.clientHeight - row.offsetHeight) / 2)
    }
  }, [rows, selectedKey])
  // Room to the right of the axis for a live step's note or a failure's message.
  const gutter =
    live || model.failureCount > 0 ? Math.min(240, Math.max(160, Math.round((trackWidth ?? 0) * 0.2))) : 112
  const domainWidth = trackWidth === null ? 800 : Math.max(120, trackWidth - 12 - gutter)
  // Keep the same array while the values hold, so rows can skip re-rendering.
  const tickKey = niceTicks(model.timeline.span, domainWidth, live).join(',')
  const ticks = useMemo(() => tickKey.split(',').map(Number), [tickKey])
  const focusable =
    rows.find(row => row.key === focusKey)?.key ?? rows.find(row => row.key === selectedKey)?.key ?? rows[0]?.key

  const focusRow = useCallback((key: string | null | undefined) => {
    if (!key) return
    setFocusKey(key)
    rowElements.current.get(key)?.focus()
  }, [])
  useEffect(() => {
    if (pendingFocus.current === null) return
    focusRow(rows[Math.min(pendingFocus.current, rows.length - 1)]?.key)
    pendingFocus.current = null
  }, [rows, focusRow])

  const clearSelection = useCallback(() => {
    if (!new URLSearchParams(window.location.search).has('node')) return
    selectedHere.current = true
    replaceSearchParams(params => {
      params.delete('node')
      params.delete('nodeRunPosition')
    })
  }, [])
  const toggle = useCallback((row: Row) => {
    setFocusKey(row.key)
    if (row.kind !== 'more') setExpanded(previous => ({ ...previous, [row.key]: !row.expanded }))
  }, [])
  const activate = useCallback(
    (row: Row, index?: number) => {
      setFocusKey(row.key)
      if (row.kind === 'more') {
        // The first newly revealed row takes the place (and the focus) of the "more" row.
        if (index !== undefined) pendingFocus.current = index
        setPages(previous => ({ ...previous, [row.parentKey]: (previous[row.parentKey] ?? 0) + 1 }))
      } else if (row.kind === 'thread') {
        if (row.expandable) toggle(row)
        const { number, threadSpecName } = row.thread.thread
        selectedHere.current = row.key !== selectedKeyRef.current
        onSelectThread?.({ name: threadSpecName, number })
        replaceSearchParams(params => {
          params.set('threadRunNumber', String(number))
          params.delete('node')
          params.delete('nodeRunPosition')
        })
      } else if (row.key === selectedKeyRef.current) {
        clearSelection()
      } else {
        const { nodeRun, thread } = row.node
        selectedHere.current = true
        replaceSearchParams(params => {
          params.set('threadRunNumber', String(thread.number))
          params.set('node', nodeRun.nodeName)
          if (nodeRun.id) params.set('nodeRunPosition', String(nodeRun.id.position))
          else params.delete('nodeRunPosition')
        })
        onSelectThread?.({ name: thread.threadSpecName, number: thread.number })
      }
    },
    [clearSelection, onSelectThread, toggle]
  )
  const registerRow = useCallback((key: string, element: HTMLDivElement | null) => {
    if (element) rowElements.current.set(key, element)
    else rowElements.current.delete(key)
  }, [])

  const closeDetails = () => {
    clearSelection()
    // A hidden step only has a row while it is selected.
    focusRow(pinnedKey && selected ? threadKey(selected.thread.number) : focusable)
  }

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    const index = rows.findIndex(row => row.key === (event.target as HTMLElement).dataset.rowKey)
    const row = rows[index]
    if (!row) return
    const keys: Record<string, () => void> = {
      ArrowDown: () => focusRow(rows[index + 1]?.key),
      ArrowUp: () => focusRow(rows[index - 1]?.key),
      Home: () => focusRow(rows[0]?.key),
      End: () => focusRow(rows[rows.length - 1]?.key),
      ArrowRight: () => {
        if (row.kind === 'more' || !row.expandable) return
        if (row.expanded && rows[index + 1]?.parentKey === row.key) focusRow(rows[index + 1]?.key)
        else toggle(row)
      },
      ArrowLeft: () => {
        if (row.kind !== 'more' && row.expandable && row.expanded) toggle(row)
        else focusRow(row.parentKey)
      },
      Enter: () => activate(row, index),
      ' ': () => activate(row, index),
      Escape: closeDetails,
    }
    if (!Object.hasOwn(keys, event.key)) return
    event.preventDefault()
    keys[event.key]()
  }

  const closeSearch = () => {
    setSearch('')
    setSearchOpen(false)
    requestAnimationFrame(() => searchButtonRef.current?.focus())
  }
  const clearFilters = () => {
    setFailuresOnly(false)
    setSearch('')
    setSearchOpen(false)
    pendingFocus.current = 0
  }

  return (
    <section aria-label="Execution timeline" className="mb-6">
      <div className="mb-2 flex flex-wrap items-center justify-between gap-3">
        <div className="flex min-w-0 items-baseline gap-3">
          <p className="flex min-w-0 items-center gap-1.5 text-sm text-muted-foreground">
            {live && (
              <>
                <span className="inline-flex items-center gap-1.5 font-medium text-blue-600">
                  <span className="relative flex h-1.5 w-1.5" aria-hidden>
                    <span className="absolute inset-0 rounded-full bg-blue-400 opacity-75 motion-safe:animate-ping" />
                    <span className="relative h-1.5 w-1.5 rounded-full bg-blue-500" />
                  </span>
                  Live
                </span>
                <span aria-hidden>·</span>
              </>
            )}
            <span className="truncate tabular-nums">
              {plural(wfRun.threadRuns.length, 'thread')} · {plural(nodeRunCount, 'node run')}
            </span>
          </p>
        </div>
        <div className="flex shrink-0 items-center gap-2">
          {model.failureCount > 0 && (
            <Button
              variant="outline"
              size="sm"
              aria-pressed={failuresOnly}
              className="gap-2 aria-pressed:bg-accent aria-pressed:text-accent-foreground"
              onClick={() => setFailuresOnly(on => !on)}
            >
              <ListFilter />
              Failures
              <span
                className={cn(
                  'rounded px-1.5 text-xs tabular-nums text-muted-foreground',
                  failuresOnly ? 'bg-background' : 'bg-muted'
                )}
              >
                {model.failureCount}
              </span>
            </Button>
          )}
          {nodeRunCount > SEARCH_THRESHOLD &&
            (searchOpen ? (
              <div className="relative">
                <Input
                  className="h-9 w-56 pr-9"
                  placeholder="Search steps"
                  aria-label="Search steps"
                  autoFocus
                  value={search}
                  onChange={event => setSearch(event.target.value)}
                  onKeyDown={event => event.key === 'Escape' && closeSearch()}
                />
                <Button
                  variant="ghost"
                  size="icon"
                  className="absolute right-1 top-1 h-7 w-7"
                  aria-label="Close search"
                  onClick={closeSearch}
                >
                  <X />
                </Button>
              </div>
            ) : (
              <Button
                ref={searchButtonRef}
                variant="outline"
                size="sm"
                className="w-9 px-0"
                aria-label="Search steps"
                onClick={() => setSearchOpen(true)}
              >
                <Search />
              </Button>
            ))}
          <TimelineLegend />
        </div>
      </div>

      <div className={cn('grid items-start', selected && 'lg:grid-cols-[minmax(0,1fr)_330px]')}>
        {!hasNodes ? (
          <div className="rounded-md border border-dashed p-8 text-center text-sm text-muted-foreground">
            No steps have run yet. The timeline fills in as the workflow runs.
          </div>
        ) : (
          <div
            className="min-w-0 overflow-hidden rounded-lg border bg-background"
            style={{ '--tl-gutter': `${gutter}px` } as CSSProperties}
          >
            <TooltipProvider delayDuration={150} skipDelayDuration={300} disableHoverableContent>
              <div ref={scrollerRef} className="max-h-[600px] scroll-pt-8 overflow-auto">
                <div className="min-w-[490px]">
                  <div className={cn(TIMELINE_GRID, 'sticky top-0 z-20 h-8 items-center border-b bg-background')}>
                    <div />
                    <div ref={trackRef} className="relative h-full">
                      {live && (
                        <span
                          className="absolute inset-y-0 right-0 bg-muted/40"
                          style={{ width: 'var(--tl-gutter)' }}
                        />
                      )}
                      <div className="absolute inset-y-0 left-3" style={{ right: 'var(--tl-gutter)' }}>
                        {ticks.map((tick, index) => {
                          const label = (
                            <span
                              key={tick}
                              className={cn(
                                'absolute top-1/2 -translate-y-1/2 whitespace-nowrap text-[11px] tabular-nums text-muted-foreground',
                                index > 0 && '-translate-x-1/2'
                              )}
                              style={{ left: `${(tick / model.timeline.span) * 100}%` }}
                            >
                              {tick === 0 ? '0' : formatDurationMs(tick)}
                            </span>
                          )
                          return index === 0 && model.timeline.start !== null ? (
                            <Tooltip key={tick}>
                              <TooltipTrigger asChild>{label}</TooltipTrigger>
                              <TooltipContent side="bottom" align="start" className="pointer-events-none text-xs">
                                Run started {utcToLocalDateTime(model.timeline.start)}
                              </TooltipContent>
                            </Tooltip>
                          ) : (
                            label
                          )
                        })}
                        {live && (
                          <span className="absolute left-full top-1/2 -translate-x-1/2 -translate-y-1/2 rounded-full bg-blue-500 px-1.5 text-[10px] font-medium leading-4 text-white">
                            now
                          </span>
                        )}
                      </div>
                    </div>
                  </div>
                  {rows.length > 0 ? (
                    <div role="tree" aria-label="Timeline steps" className="py-1" onKeyDown={onKeyDown}>
                      {rows.map((row, index) => (
                        <TimelineRow
                          key={row.key}
                          row={row}
                          index={index}
                          model={model}
                          spec={wfSpec}
                          now={model.timeline.now}
                          ticks={ticks}
                          selected={row.key === selectedKey}
                          focusable={row.key === focusable}
                          onActivate={activate}
                          onToggle={toggle}
                          rowRef={registerRow}
                        />
                      ))}
                    </div>
                  ) : (
                    <div className="px-3 py-6 text-center text-sm text-muted-foreground">
                      No steps match.
                      <Button variant="link" size="sm" onClick={clearFilters}>
                        Clear filters
                      </Button>
                    </div>
                  )}
                </div>
              </div>
            </TooltipProvider>
            {model.missingThreads > 0 && (
              <p className="border-t px-3 py-2 text-xs text-muted-foreground">
                {model.missingThreads === 1
                  ? '1 thread run isn’t shown'
                  : `${model.missingThreads.toLocaleString()} thread runs aren’t shown`}{' '}
                ({wfRun.status === LHStatus.COMPLETED ? 'archived' : 'archived or queued'}).
              </p>
            )}
          </div>
        )}
        {selected && (
          <TimelineSidebar
            key={selected.key}
            selected={selected}
            childThreads={model.children.get(selected.key) ?? []}
            wfRun={wfRun}
            wfSpec={wfSpec}
            onShowInDiagram={onShowInDiagram}
            onSelectThread={thread => {
              setFailuresOnly(false)
              setSearch('')
              setSearchOpen(false)
              applyReveal(revealThread(model, thread.number))
              const key = threadKey(thread.number)
              pendingScroll.current = key
              replaceSearchParams(params => {
                params.set('threadRunNumber', String(thread.number))
                params.delete('node')
                params.delete('nodeRunPosition')
              })
              onSelectThread?.(thread)
              requestAnimationFrame(() => focusRow(key))
            }}
            onClose={closeDetails}
          />
        )}
      </div>
    </section>
  )
}
