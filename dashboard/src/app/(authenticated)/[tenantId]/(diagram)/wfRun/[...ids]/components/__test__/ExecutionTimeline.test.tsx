import type { WfRunResponse } from '@/app/actions/getWfRun'
import { useLiveTime } from '@/app/hooks/useLiveTime'
import { fireEvent, render, screen } from '@testing-library/react'
import { LHStatus, NodeRun, TaskNode, ThreadRun, Timestamp, WfRun, WfSpec } from 'littlehorse-client/proto'
import { ExecutionTimeline } from '../ExecutionTimeline'

jest.mock('../../../../components/Sidebar', () => ({ Sidebar: () => <div>Step details</div> }))
jest.mock('@/app/hooks/useLiveTime', () => ({ useLiveTime: jest.fn() }))
let params = new URLSearchParams()
jest.mock('next/navigation', () => ({ useSearchParams: () => params }))

global.ResizeObserver = class {
  observe() {}
  disconnect() {}
  unobserve() {}
}

const clock = jest.mocked(useLiveTime)
const replaceState = jest.spyOn(window.history, 'replaceState')
const spec = WfSpec.create({ entrypointThreadName: 'main' })
const time = (milliseconds: number) => Timestamp.fromDate(new Date(milliseconds))
const fixture = (count = 3, status = LHStatus.COMPLETED): WfRunResponse['wfRun'] => ({
  ...WfRun.create({
    status,
    startTime: time(0),
    ...(status === LHStatus.COMPLETED ? { endTime: time(count * 1000) } : {}),
  }),
  threadRuns: [
    {
      ...ThreadRun.create({ number: 0, threadSpecName: 'main', status }),
      nodeRuns: Array.from({ length: count }, (_, position) =>
        NodeRun.create({
          id: { threadRunNumber: 0, position },
          nodeName: `step-${position}`,
          threadSpecName: 'main',
          status,
          arrivalTime: time(position * 1000),
          nodeType: { oneofKind: 'task', task: {} },
          ...(status === LHStatus.COMPLETED ? { endTime: time((position + 1) * 1000) } : {}),
        })
      ),
    },
  ],
})
const renderTimeline = (wfRun: WfRunResponse['wfRun'], props: Partial<Parameters<typeof ExecutionTimeline>[0]> = {}) =>
  render(<ExecutionTimeline wfRun={wfRun} wfSpec={spec} {...props} />)
const step = (name: string | RegExp) =>
  screen.getByRole('treeitem', { name: typeof name === 'string' ? new RegExp(`^${name},`) : name })

beforeEach(() => {
  params = new URLSearchParams()
  clock.mockReturnValue(4000)
  window.history.replaceState(null, '', '/')
  replaceState.mockClear()
})

it('starts at the entrypoint thread and hides structural steps', () => {
  const wfRun = fixture()
  wfRun.threadRuns[0].nodeRuns[0].nodeType = { oneofKind: 'entrypoint', entrypoint: {} }
  renderTimeline(wfRun)
  const rows = screen.getAllByRole('treeitem')
  expect(rows[0]).toHaveAccessibleName(/^Thread main #0, entrypoint thread, completed, 3s$/)
  expect(screen.queryByRole('treeitem', { name: /^step-0,/ })).not.toBeInTheDocument()
  expect(step('step-1')).toHaveAccessibleName(/step-1, task, main #0 position 1, completed, 1s, started at \+1s/)
  expect(screen.getByText('1 thread · 3 node runs')).toBeInTheDocument()
})

it('keeps the selection in the URL that the diagram and its details panel read', () => {
  const selectThread = jest.fn()
  const { rerender } = renderTimeline(fixture(), { onSelectThread: selectThread })
  fireEvent.click(step('step-1'))
  expect(replaceState).toHaveBeenLastCalledWith(null, '', '?threadRunNumber=0&node=step-1&nodeRunPosition=1')
  expect(selectThread).toHaveBeenCalledWith({ name: 'main', number: 0 })
  expect(screen.queryByLabelText('Selected step details')).not.toBeInTheDocument()

  params = new URLSearchParams('threadRunNumber=0&node=step-1&nodeRunPosition=1')
  rerender(<ExecutionTimeline wfRun={fixture()} wfSpec={spec} />)
  expect(step('step-1')).toHaveAttribute('aria-selected', 'true')
  fireEvent.keyDown(step('step-1'), { key: 'Escape' })
  expect(replaceState).toHaveBeenLastCalledWith(null, '', '?threadRunNumber=0')

  fireEvent.click(step('step-1'))
  expect(replaceState).toHaveBeenLastCalledWith(null, '', '?threadRunNumber=0')
})

it('highlights a step selected in the diagram', () => {
  params = new URLSearchParams('threadRunNumber=0&node=step-2&nodeRunPosition=2')
  renderTimeline(fixture())
  expect(step('step-2')).toHaveAttribute('aria-selected', 'true')
  expect(step('step-1')).toHaveAttribute('aria-selected', 'false')
})

it('toggles a thread row and selects its thread', () => {
  const selectThread = jest.fn()
  renderTimeline(fixture(), { onSelectThread: selectThread })
  const thread = screen.getAllByRole('treeitem')[0]
  expect(thread).toHaveAttribute('aria-expanded', 'true')
  fireEvent.click(thread)
  expect(thread).toHaveAttribute('aria-expanded', 'false')
  expect(screen.getAllByRole('treeitem')).toHaveLength(1)
  expect(selectThread).toHaveBeenCalledWith({ name: 'main', number: 0 })
  expect(replaceState).toHaveBeenLastCalledWith(null, '', '?threadRunNumber=0')
})

it('shows a failures filter only when something failed', () => {
  renderTimeline(fixture())
  expect(screen.queryByRole('button', { name: /Failures/ })).not.toBeInTheDocument()
})

it('filters to failed steps and tints only unhandled failures', () => {
  const wfRun = fixture()
  wfRun.threadRuns[0].nodeRuns[1] = NodeRun.create({
    ...wfRun.threadRuns[0].nodeRuns[1],
    status: LHStatus.ERROR,
    endTime: undefined,
    errorMessage: 'Payment provider declined\nstack trace',
  })
  renderTimeline(wfRun)
  expect(step('step-1')).toHaveClass('bg-yellow-50')
  expect(screen.getByText('Payment provider declined')).toHaveClass('text-yellow-700')
  const filter = screen.getByRole('button', { name: /Failures/ })
  fireEvent.click(filter)
  expect(filter).toHaveAttribute('aria-pressed', 'true')
  expect(screen.getAllByRole('treeitem').map(row => row.getAttribute('aria-label')?.split(',')[0])).toEqual([
    'Thread main #0',
    'step-1',
  ])
})

it('filters out completed steps even when the whole run failed', () => {
  const wfRun = fixture(3, LHStatus.COMPLETED)
  wfRun.status = LHStatus.ERROR
  wfRun.threadRuns[0].status = LHStatus.ERROR
  wfRun.threadRuns[0].nodeRuns[2] = NodeRun.create({ ...wfRun.threadRuns[0].nodeRuns[2], status: LHStatus.ERROR })
  renderTimeline(wfRun)
  fireEvent.click(screen.getByRole('button', { name: /Failures/ }))
  expect(screen.getAllByRole('treeitem').map(row => row.getAttribute('aria-label')?.split(',')[0])).toEqual([
    'Thread main #0',
    'step-2',
  ])
})

it('labels handled failures quietly', () => {
  const wfRun = fixture()
  wfRun.threadRuns[0].nodeRuns[1] = NodeRun.create({
    ...wfRun.threadRuns[0].nodeRuns[1],
    status: LHStatus.ERROR,
    endTime: undefined,
    errorMessage: 'Task execution failed',
    failures: [{ failureName: 'TASK_FAILURE', message: 'Task execution failed', wasProperlyHandled: true }],
  })
  renderTimeline(wfRun)
  expect(step('step-1')).not.toHaveClass('bg-yellow-50')
  expect(screen.getByText('Task execution failed · handled')).toHaveClass('text-muted-foreground')
})

it('offers search on large runs and recovers from no matches', () => {
  renderTimeline(fixture(60))
  fireEvent.click(screen.getByRole('button', { name: 'Search steps' }))
  fireEvent.change(screen.getByRole('textbox', { name: 'Search steps' }), { target: { value: 'step-42' } })
  expect(screen.getAllByRole('treeitem')).toHaveLength(2)
  fireEvent.change(screen.getByRole('textbox', { name: 'Search steps' }), { target: { value: 'nonexistent' } })
  expect(screen.getByText('No steps match.')).toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }))
  expect(screen.getAllByRole('treeitem')).toHaveLength(61)
  expect(screen.queryByRole('textbox', { name: 'Search steps' })).not.toBeInTheDocument()
})

it('bounds rendered steps even when a workflow has ten thousand of them', () => {
  renderTimeline(fixture(10_001))
  expect(screen.getAllByRole('treeitem', { name: /^step-\d+,/ })).toHaveLength(200)
  expect(step('step-99')).toBeInTheDocument()
  expect(step('step-10000')).toBeInTheDocument()
  expect(screen.queryByRole('treeitem', { name: /^step-100,/ })).not.toBeInTheDocument()
  fireEvent.click(screen.getByRole('treeitem', { name: 'Show 200 more, 9801 hidden' }))
  expect(screen.getAllByRole('treeitem', { name: /^step-\d+,/ })).toHaveLength(400)
  fireEvent.click(screen.getByRole('button', { name: 'Search steps' }))
  fireEvent.change(screen.getByRole('textbox', { name: 'Search steps' }), { target: { value: 'step-5000' } })
  expect(step('step-5000')).toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Close search' }))
  fireEvent.click(screen.getByRole('treeitem', { name: /^Thread main/ }))
  expect(screen.getByRole('tree').querySelectorAll('span').length).toBeLessThan(100)
})

it('moves through rows with the keyboard', () => {
  renderTimeline(fixture())
  const [thread, first] = screen.getAllByRole('treeitem')
  thread.focus()
  fireEvent.keyDown(thread, { key: 'ArrowDown' })
  expect(first).toHaveFocus()
  fireEvent.keyDown(first, { key: 'ArrowLeft' })
  expect(thread).toHaveFocus()
  fireEvent.keyDown(thread, { key: 'ArrowLeft' })
  expect(thread).toHaveAttribute('aria-expanded', 'false')
  fireEvent.keyDown(thread, { key: 'ArrowRight' })
  expect(thread).toHaveAttribute('aria-expanded', 'true')
  fireEvent.keyDown(step('step-2'), { key: 'Enter' })
  expect(replaceState).toHaveBeenLastCalledWith(null, '', '?threadRunNumber=0&node=step-2&nodeRunPosition=2')
})

it('refreshes active durations and stops the shared clock for completed workflows', () => {
  const wfRun = fixture(1, LHStatus.RUNNING)
  const { rerender } = renderTimeline(wfRun)
  expect(clock).toHaveBeenLastCalledWith(true)
  expect(step('step-0')).toHaveAccessibleName(/step-0, task, main #0 position 0, running, 4s so far/)
  expect(screen.getByText('Live')).toBeInTheDocument()
  expect(screen.getByText('now')).toBeInTheDocument()
  clock.mockReturnValue(6000)
  rerender(<ExecutionTimeline wfRun={wfRun} wfSpec={spec} />)
  expect(step('step-0')).toHaveAccessibleName(/running, 6s so far/)
  rerender(<ExecutionTimeline wfRun={fixture(1)} wfSpec={spec} />)
  expect(clock).toHaveBeenLastCalledWith(false)
  expect(screen.queryByText('Live')).not.toBeInTheDocument()
  expect(screen.queryByText('now')).not.toBeInTheDocument()
})

it('notes thread runs it cannot show', () => {
  const wfRun = fixture()
  wfRun.greatestThreadrunNumber = 3
  renderTimeline(wfRun)
  expect(screen.getByText('3 thread runs aren’t shown (archived or queued).')).toBeInTheDocument()
})

it('renders a useful empty state before a run reaches its first node', () => {
  renderTimeline({ ...WfRun.create({ status: LHStatus.STARTING }), threadRuns: [] })
  expect(screen.getByText('No steps have run yet. The timeline fills in as the workflow runs.')).toBeInTheDocument()
  expect(screen.queryByText(/aren’t shown/)).not.toBeInTheDocument()
  expect(screen.queryByRole('tree')).not.toBeInTheDocument()
})

it('opens the selected occurrence and restores focus when details close', () => {
  const wfRun = fixture()
  const wfSpec = WfSpec.create({
    threadSpecs: { main: { nodes: { 'step-1': { node: { oneofKind: 'task', task: TaskNode.create() } } } } },
  })
  params = new URLSearchParams('threadRunNumber=0&node=step-1&nodeRunPosition=1')
  const onShowInDiagram = jest.fn()
  renderTimeline(wfRun, { wfSpec, onShowInDiagram })
  expect(screen.getByText('Step details')).toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Show in diagram' }))
  expect(onShowInDiagram).toHaveBeenCalled()
  fireEvent.keyDown(screen.getByRole('button', { name: 'Close step details' }), { key: 'Escape' })
  expect(step('step-1')).toHaveFocus()
})
