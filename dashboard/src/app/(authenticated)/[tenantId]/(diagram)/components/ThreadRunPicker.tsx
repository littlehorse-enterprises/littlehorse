import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { cn } from '@/components/utils'
import { useWhoAmI } from '@/contexts/WhoAmIContext'
import { LHStatus, Variable, WfRun } from 'littlehorse-client/proto'
import {
  ArchiveIcon,
  CheckIcon,
  ChevronDownIcon,
  ChevronLeftIcon,
  ChevronRightIcon,
  CornerLeftUpIcon,
  HourglassIcon,
} from 'lucide-react'
import { FC, KeyboardEvent, useEffect, useId, useMemo, useRef, useState } from 'react'
import {
  getLoadedThreadRuns,
  NavigableThreadRun,
  THREAD_RUN_PAGE_SIZE,
  useThreadRunPagination,
  useThreadRuns,
} from '../hooks/useThreadRunPagination'
import { WF_RUN_STATUS } from './Sidebar/Components/StatusColor'
import { Facet, FacetKey, formatNumberRanges, getFacets, getInputPreview, getRunDetail } from './threadRunContext'

// Same threshold as the tenant selector: below it, scanning the list is faster than typing.
const SEARCH_THRESHOLD = 8
const MAX_RESULTS = 50

const QUEUED_PILL = 'bg-amber-100 text-amber-800'
const ARCHIVED_PILL = 'bg-gray-200 text-gray-700'

const titleCase = (value: string) => value.charAt(0) + value.slice(1).toLowerCase()

const stateStyle = (run: Pick<NavigableThreadRun, 'navigationState' | 'status'>) => {
  if (run.navigationState === 'Queued')
    return { Icon: HourglassIcon, icon: 'text-amber-600', pill: QUEUED_PILL, label: 'Queued' }
  if (run.navigationState === 'Archived')
    return { Icon: ArchiveIcon, icon: 'text-gray-500', pill: ARCHIVED_PILL, label: 'Archived' }
  const { Icon, textColor, backgroundColor } = WF_RUN_STATUS[run.status]
  return { Icon, icon: textColor, pill: cn(backgroundColor, textColor), label: titleCase(LHStatus[run.status]) }
}

const describe = (run: NavigableThreadRun) =>
  run.navigationState === 'Queued'
    ? 'Queued: not started yet'
    : `${run.navigationState === 'Archived' ? 'Archived, ' : ''}${titleCase(LHStatus[run.status])}`

const statusPill = (status: LHStatus) => cn(WF_RUN_STATUS[status].backgroundColor, WF_RUN_STATUS[status].textColor)
const FACET_PILL: Record<FacetKey, string> = {
  all: 'bg-muted text-foreground',
  failed: statusPill(LHStatus.EXCEPTION),
  running: statusPill(LHStatus.RUNNING),
  halted: statusPill(LHStatus.HALTED),
  completed: statusPill(LHStatus.COMPLETED),
  queued: QUEUED_PILL,
  archived: ARCHIVED_PILL,
}

const FacetChip: FC<{ facet: Facet; pressed?: boolean; detail?: string; onClick: () => void }> = ({
  facet,
  pressed,
  detail,
  onClick,
}) => (
  <button
    type="button"
    aria-pressed={pressed}
    title={facet.key === 'all' ? 'All thread runs' : `Show ${facet.label.toLowerCase()} thread runs`}
    onClick={onClick}
    className={cn(
      'shrink-0 rounded px-2 py-0.5 text-xs font-medium tabular-nums hover:brightness-95',
      pressed !== undefined && 'min-h-7',
      'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
      FACET_PILL[facet.key],
      pressed && 'ring-2 ring-ring ring-offset-1'
    )}
  >
    {facet.numbers.length} {facet.label.toLowerCase()}
    {detail && <span className="font-normal"> {detail}</span>}
  </button>
)

const RunSummary: FC<{
  run?: NavigableThreadRun
  number: number
  name: string
  digits: number
  context?: string
}> = ({ run, number, name, digits, context }) => {
  const style = run && stateStyle(run)
  return (
    <span className="flex min-w-0 flex-1 items-start gap-2.5">
      {style ? (
        <style.Icon aria-hidden className={cn('mt-0.5 h-4 w-4 shrink-0', style.icon)} />
      ) : (
        <span className="h-4 w-4 shrink-0" />
      )}
      <span
        className="shrink-0 text-right font-mono text-xs tabular-nums leading-5 text-muted-foreground"
        style={{ minWidth: `${digits + 1}ch` }}
      >
        #{number}
      </span>
      <span className="flex min-w-0 flex-1 flex-col gap-1">
        {/* The state pill wraps under the name on narrow screens so long names keep their distinguishing suffix. */}
        <span className="flex min-w-0 flex-wrap items-start gap-x-3 gap-y-1">
          <span className="line-clamp-3 min-w-0 flex-auto text-left font-medium leading-5 [overflow-wrap:anywhere] group-aria-selected:font-semibold">
            {name}
          </span>
          {style && (
            <span className={cn('shrink-0 rounded px-1.5 py-0.5 text-xs font-medium', style.pill)}>{style.label}</span>
          )}
        </span>
        {context && (
          <span className="line-clamp-2 text-left text-xs font-normal leading-[1.125rem] text-muted-foreground [overflow-wrap:anywhere]">
            {context}
          </span>
        )}
      </span>
    </span>
  )
}

type Props = {
  wfRun: WfRun
  selected: { name: string; number: number }
  onSelect: (run: NavigableThreadRun) => void
  /** The WfRun's variables, used to show what each run works on. */
  variables?: Variable[]
}

const pageOf = (numbers: number[], number: number) =>
  Math.floor(Math.max(0, numbers.indexOf(number)) / THREAD_RUN_PAGE_SIZE) + 1

export const ThreadRunPicker: FC<Props> = ({ wfRun, selected, onSelect, variables }) => {
  const { tenantId } = useWhoAmI()
  const listId = useId()
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [facetKey, setFacetKey] = useState<FacetKey>('all')
  const [requestedPage, setPage] = useState(1)
  const [highlighted, setHighlighted] = useState<number | null>(null)
  const inputRef = useRef<HTMLInputElement>(null)
  const listRef = useRef<HTMLDivElement>(null)

  const total = wfRun.greatestThreadrunNumber + 1
  const showSearch = total > SEARCH_THRESHOLD
  const digits = String(Math.max(0, total - 1)).length
  const facets = useMemo(() => getFacets(wfRun), [wfRun])
  // A facet disappears when it empties, e.g. once the queue drains; fall back to every run.
  const facet = facets.find(({ key }) => key === facetKey) ?? facets[0]
  const totalPages = Math.max(1, Math.ceil(facet.numbers.length / THREAD_RUN_PAGE_SIZE))
  const page = Math.min(requestedPage, totalPages)
  const { threadRuns: pageRuns, isLoading: pageLoading } = useThreadRunPagination({
    wfRun,
    page,
    tenantId,
    numbers: facet.numbers,
    // Archived and queued rows cost one request each, so only look them up while the list is open.
    paused: !open,
  })
  const loadedRuns = useMemo(() => getLoadedThreadRuns(wfRun), [wfRun])

  const trimmed = query.trim().toLowerCase()
  const numberMatch = /^#?(\d+)$/.exec(trimmed)
  const jumpNumber = numberMatch ? Number(numberMatch[1]) : undefined
  const jumpInRange = jumpNumber !== undefined && jumpNumber < total
  const { threadRuns: jumpRuns, isLoading: jumpLoading } = useThreadRuns({
    wfRun,
    numbers: open && jumpInRange ? [jumpNumber] : [],
    tenantId,
  })

  const contextOf = (run: NavigableThreadRun) =>
    [getInputPreview(run, wfRun, variables), getRunDetail(run, wfRun)].filter(Boolean).join(' · ')

  const options = useMemo(() => {
    if (!trimmed) return pageRuns
    const inFacet = new Set(facet.numbers)
    const byNumber = new Map<number, NavigableThreadRun>()
    jumpRuns.forEach(run => byNumber.set(run.number, run))
    if (!trimmed.startsWith('#')) {
      for (const run of [...loadedRuns, ...pageRuns]) {
        if (byNumber.has(run.number) || !inFacet.has(run.number)) continue
        const text = `${run.threadSpecName} ${stateStyle(run).label} ${contextOf(run)}`.toLowerCase()
        if (text.includes(trimmed)) byNumber.set(run.number, run)
      }
    }
    return [...byNumber.values()].slice(0, MAX_RESULTS)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [trimmed, pageRuns, jumpRuns, loadedRuns, facet, variables])

  const selectable = options.filter(run => run.navigationState !== 'Queued')
  const loading = trimmed ? jumpLoading : pageLoading

  // Keep the highlight on a selectable option as the list changes (paging, searching, polling).
  useEffect(() => {
    if (!open) return
    if (highlighted !== null && selectable.some(run => run.number === highlighted)) return
    // Typing a queued run's number must not arm Enter for some other run that merely mentions that number.
    const [first] = options
    const queuedJump = first?.navigationState === 'Queued' && first.number === jumpNumber
    setHighlighted(queuedJump ? null : (selectable[0]?.number ?? null))
  }, [open, highlighted, selectable, options, jumpNumber])

  useEffect(() => {
    if (highlighted === null) return
    document.getElementById(`${listId}-${highlighted}`)?.scrollIntoView({ block: 'nearest' })
  }, [highlighted, listId])

  const selectedRun =
    loadedRuns.find(run => run.number === selected.number) ?? pageRuns.find(run => run.number === selected.number)
  const parentRun =
    selectedRun?.parentThreadId === undefined
      ? undefined
      : loadedRuns.find(run => run.number === selectedRun.parentThreadId)

  const showFacet = (key: FacetKey) => {
    const numbers = facets.find(candidate => candidate.key === key)?.numbers ?? []
    setFacetKey(key)
    setPage(pageOf(numbers, selected.number))
    setHighlighted(numbers.includes(selected.number) ? selected.number : null)
  }

  const changeOpen = (next: boolean, key: FacetKey = 'all') => {
    setOpen(next)
    setQuery('')
    if (next) showFacet(key)
  }

  const choose = (run?: NavigableThreadRun) => {
    if (!run || run.navigationState === 'Queued') return
    changeOpen(false)
    if (run.number !== selected.number) onSelect(run)
  }

  const turnPage = (next: number) => {
    if (next < 1 || next > totalPages) return
    setPage(next)
    setHighlighted(null)
  }

  const onKeyDown = (event: KeyboardEvent) => {
    const index = selectable.findIndex(run => run.number === highlighted)
    const move = (to: number) => {
      event.preventDefault()
      const run = selectable[Math.max(0, Math.min(selectable.length - 1, to))]
      if (run) setHighlighted(run.number)
    }
    if (event.key === 'ArrowDown') move(index + 1)
    else if (event.key === 'ArrowUp') move(index - 1)
    else if (event.key === 'Home' && !trimmed) move(0)
    else if (event.key === 'End' && !trimmed) move(selectable.length - 1)
    else if ((event.key === 'PageDown' || event.key === 'PageUp') && !trimmed) {
      event.preventDefault()
      turnPage(page + (event.key === 'PageDown' ? 1 : -1))
    } else if (event.key === 'Enter') {
      event.preventDefault()
      choose(selectable[index])
    }
  }

  const firstOnPage = (page - 1) * THREAD_RUN_PAGE_SIZE
  const lastOnPage = Math.min(facet.numbers.length, page * THREAD_RUN_PAGE_SIZE) - 1
  const pageLabel =
    facet.key === 'all'
      ? `#${firstOnPage}–${lastOnPage} of ${total}`
      : `${firstOnPage + 1}–${lastOnPage + 1} of ${facet.numbers.length} ${facet.label.toLowerCase()}`
  const activeDescendant = highlighted === null ? undefined : `${listId}-${highlighted}`
  const stateFacets = facets.filter(({ key }) => key !== 'all')
  const showFilters = showSearch && stateFacets.length > 1
  // A handful of healthy runs is read faster from the list itself than from a summary.
  const showSummary = showSearch || stateFacets.some(({ key }) => key !== 'running' && key !== 'completed')
  const queueDetail = (key: FacetKey) =>
    key === 'queued' ? `(${formatNumberRanges(wfRun.threadRunQueue)})` : undefined

  let emptyMessage = `No ${facet.key === 'all' ? '' : `${facet.label.toLowerCase()} `}thread runs on this page`
  if (trimmed && jumpNumber !== undefined && !jumpInRange) emptyMessage = `No thread run #${jumpNumber}`
  else if (trimmed) emptyMessage = 'No matching thread runs'

  return (
    <div className="flex min-w-0 flex-col gap-1.5">
      <Popover open={open} onOpenChange={next => changeOpen(next)}>
        <PopoverTrigger
          aria-haspopup="listbox"
          onKeyDown={event => {
            if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return
            event.preventDefault()
            changeOpen(true)
          }}
          title={`${selected.name} #${selected.number}${selectedRun ? ` (${describe(selectedRun)})` : ''}`}
          className="flex min-h-10 w-full min-w-0 items-center gap-2.5 rounded-md border border-input bg-background px-3 py-2 text-sm ring-offset-background hover:bg-accent/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 sm:w-[32rem] sm:max-w-full"
        >
          <span className="sr-only">Thread run</span>
          <RunSummary
            run={selectedRun}
            number={selected.number}
            name={selected.name}
            digits={String(selected.number).length}
            context={selectedRun && contextOf(selectedRun)}
          />
          <ChevronDownIcon aria-hidden className="h-4 w-4 shrink-0 opacity-50" />
        </PopoverTrigger>
        <PopoverContent
          align="start"
          collisionPadding={12}
          className="flex max-h-[min(30rem,var(--radix-popover-content-available-height))] w-[var(--radix-popover-trigger-width)] max-w-[calc(100vw-2rem)] flex-col p-0"
          onOpenAutoFocus={event => {
            event.preventDefault()
            ;(showSearch ? inputRef.current : listRef.current)?.focus()
          }}
        >
          <div className="flex shrink-0 flex-col gap-3 border-b px-4 py-3">
            <div className="flex items-center gap-3">
              {showSearch ? (
                <Input
                  ref={inputRef}
                  value={query}
                  onChange={event => setQuery(event.target.value)}
                  onKeyDown={onKeyDown}
                  placeholder="Search #, name, input or error"
                  role="combobox"
                  aria-label="Search thread runs by number, name, input or error"
                  aria-expanded
                  aria-controls={listId}
                  aria-autocomplete="list"
                  aria-activedescendant={activeDescendant}
                  className="h-9 min-w-0 flex-1"
                />
              ) : (
                <span className="flex-1 text-sm font-semibold">Thread runs</span>
              )}
              {!showFilters && (
                <span className="shrink-0 text-xs tabular-nums text-muted-foreground">{total} total</span>
              )}
            </div>
            {showFilters && (
              <div role="group" aria-label="Filter thread runs by state" className="flex flex-wrap gap-2">
                {facets.map(candidate => (
                  <FacetChip
                    key={candidate.key}
                    facet={candidate}
                    pressed={candidate.key === facet.key}
                    onClick={() => {
                      showFacet(candidate.key)
                      inputRef.current?.focus()
                    }}
                  />
                ))}
              </div>
            )}
          </div>

          <div
            ref={listRef}
            id={listId}
            role="listbox"
            aria-label="Thread runs"
            tabIndex={showSearch ? -1 : 0}
            aria-activedescendant={showSearch ? undefined : activeDescendant}
            onKeyDown={showSearch ? undefined : onKeyDown}
            className="min-h-0 flex-1 overflow-y-auto overscroll-contain p-1.5 outline-none"
          >
            {options.map(run => {
              const isSelected = run.number === selected.number
              const queued = run.navigationState === 'Queued'
              const context = contextOf(run)
              return (
                <div
                  key={run.number}
                  id={`${listId}-${run.number}`}
                  role="option"
                  aria-selected={isSelected}
                  aria-disabled={queued || undefined}
                  title={`${run.threadSpecName} #${run.number}: ${describe(run)}${context ? `\n${context}` : ''}`}
                  onMouseMove={() => !queued && setHighlighted(run.number)}
                  onClick={() => choose(run)}
                  className={cn(
                    'group flex cursor-pointer items-start gap-2.5 rounded-sm px-2.5 py-2.5 text-sm',
                    run.number === highlighted && 'bg-accent',
                    queued && 'cursor-not-allowed opacity-60'
                  )}
                >
                  <RunSummary
                    run={run}
                    number={run.number}
                    name={run.threadSpecName}
                    digits={digits}
                    context={context}
                  />
                  <CheckIcon aria-hidden className={cn('mt-0.5 h-4 w-4 shrink-0', !isSelected && 'invisible')} />
                </div>
              )
            })}
            {loading && (
              <div role="status" className="px-2.5 py-2.5 text-sm text-muted-foreground">
                Loading thread runs…
              </div>
            )}
            {!loading && !options.length && (
              <div className="px-2.5 py-2.5 text-sm text-muted-foreground">{emptyMessage}</div>
            )}
          </div>

          {trimmed
            ? jumpNumber === undefined &&
              loadedRuns.length < total && (
                <p className="shrink-0 border-t px-4 py-2.5 text-xs leading-[1.125rem] text-muted-foreground">
                  Archived and queued runs off this page are matched by number.
                </p>
              )
            : totalPages > 1 && (
                <div className="flex shrink-0 items-center justify-between gap-2 border-t px-3 py-1.5">
                  <Button
                    variant="ghost"
                    size="icon"
                    className="h-8 w-8"
                    aria-label="Previous thread runs"
                    disabled={page === 1}
                    onClick={() => turnPage(page - 1)}
                  >
                    <ChevronLeftIcon className="h-4 w-4" />
                  </Button>
                  <span className="text-xs tabular-nums text-muted-foreground" aria-live="polite">
                    {pageLabel}
                  </span>
                  <Button
                    variant="ghost"
                    size="icon"
                    className="h-8 w-8"
                    aria-label="Next thread runs"
                    disabled={page === totalPages}
                    onClick={() => turnPage(page + 1)}
                  >
                    <ChevronRightIcon className="h-4 w-4" />
                  </Button>
                </div>
              )}
        </PopoverContent>
      </Popover>

      {(showSummary || parentRun) && (
        <div role="group" aria-label="Thread run summary" className="flex flex-wrap items-center gap-1.5 text-xs">
          {showSummary && (
            <>
              <span className="text-muted-foreground">{total} thread runs:</span>
              {stateFacets.map(candidate => (
                <FacetChip
                  key={candidate.key}
                  facet={candidate}
                  detail={queueDetail(candidate.key)}
                  onClick={() => changeOpen(true, candidate.key)}
                />
              ))}
            </>
          )}
          {parentRun && (
            <button
              type="button"
              onClick={() => onSelect(parentRun)}
              className="inline-flex shrink-0 items-center gap-1 rounded px-1.5 py-0.5 font-medium text-blue-600 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
            >
              <CornerLeftUpIcon aria-hidden className="h-3 w-3" />
              Parent #{parentRun.number} {parentRun.threadSpecName}
            </button>
          )}
        </div>
      )}
    </div>
  )
}
