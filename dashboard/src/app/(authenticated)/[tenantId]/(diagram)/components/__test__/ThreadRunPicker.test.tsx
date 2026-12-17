import { fireEvent, render, screen, within } from '@testing-library/react'
import { InactiveThreadRun, LHStatus, ThreadRun, Variable, WfRun } from 'littlehorse-client/proto'
import { ThreadRunPicker } from '../ThreadRunPicker'

const run = (number: number, threadSpecName: string, status = LHStatus.RUNNING) =>
  ThreadRun.create({ number, threadSpecName, status })

// #2 is archived and #10 is queued, so neither is held by the WfRun.
const inactive: Record<number, InactiveThreadRun> = {
  2: { threadRun: run(2, 'refund', LHStatus.COMPLETED), inactiveReason: { oneofKind: 'archived', archived: {} } },
  10: { threadRun: run(10, 'ship-10'), inactiveReason: { oneofKind: 'queued', queued: { inputVars: {} } } },
}

jest.mock('@/contexts/WhoAmIContext', () => ({ useWhoAmI: () => ({ tenantId: 'tenant' }) }))
jest.mock('@/app/actions/getArchivedThreadRun', () => ({ getArchivedThreadRun: jest.fn() }))
jest.mock('swr', () => ({
  __esModule: true,
  default: (key: [string, string, unknown, number[]] | null) => ({
    data: key?.[3].map(number => inactive[number]),
    isLoading: false,
  }),
}))

const wfRun = WfRun.create({
  id: { id: 'run' },
  greatestThreadrunNumber: 11,
  threadRunQueue: [10],
  threadRuns: [
    run(0, 'entrypoint'),
    run(1, 'charge', LHStatus.COMPLETED),
    ...[3, 4, 5, 6, 7, 8, 9].map(number => run(number, `ship-${number}`)),
    { ...run(11, 'notify', LHStatus.EXCEPTION), errorMessage: 'Card declined', parentThreadId: 0 },
  ],
})

const variables = [
  Variable.create({
    id: { wfRunId: { id: 'run' }, threadRunNumber: 7, name: 'INPUT' },
    value: { value: { oneofKind: 'str', str: 'order-1007' } },
  }),
]

const renderPicker = (selected = { name: 'refund', number: 2 }) => {
  const onSelect = jest.fn()
  render(<ThreadRunPicker wfRun={wfRun} selected={selected} onSelect={onSelect} variables={variables} />)
  fireEvent.click(screen.getByRole('button', { name: /Thread run/ }))
  return { onSelect, search: screen.getByRole('combobox', { name: /Search thread runs/ }) }
}

const option = (name: RegExp) => screen.getByRole('option', { name })

beforeAll(() => {
  Element.prototype.scrollIntoView = jest.fn()
})

it('shows the selected run and each run state with its real number', () => {
  renderPicker()
  expect(screen.getByRole('button', { name: /Thread run #2 refund Archived/ })).toBeInTheDocument()
  expect(option(/#2 refund Archived/)).toHaveAttribute('aria-selected', 'true')
  expect(option(/#1 charge Completed/)).toHaveAttribute('aria-selected', 'false')
  expect(screen.getByText('#0–9 of 12')).toBeInTheDocument()
})

it('jumps to any run by number, including runs on other pages', () => {
  const { onSelect, search } = renderPicker()
  fireEvent.change(search, { target: { value: '#11' } })
  expect(screen.getAllByRole('option')).toHaveLength(1)
  fireEvent.keyDown(search, { key: 'Enter' })
  expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({ number: 11, navigationState: 'Active' }))
})

it('keeps queued runs visible but not selectable', () => {
  const { onSelect, search } = renderPicker()
  fireEvent.change(search, { target: { value: '10' } })
  const queued = option(/#10 ship-10 Queued/)
  expect(queued).toHaveAttribute('aria-disabled', 'true')
  fireEvent.click(queued)
  fireEvent.keyDown(search, { key: 'Enter' })
  expect(onSelect).not.toHaveBeenCalled()
})

it('matches names and moves through results with the keyboard', () => {
  const { onSelect, search } = renderPicker({ name: 'entrypoint', number: 0 })
  fireEvent.change(search, { target: { value: 'ship' } })
  expect(screen.getAllByRole('option').map(o => within(o).getByText(/^#/).textContent)).toEqual([
    '#3',
    '#4',
    '#5',
    '#6',
    '#7',
    '#8',
    '#9',
  ])
  fireEvent.keyDown(search, { key: 'ArrowDown' })
  fireEvent.keyDown(search, { key: 'Enter' })
  expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({ number: 4 }))
})

it('pages through runs with PageDown and skips queued runs when highlighting', () => {
  const { onSelect, search } = renderPicker()
  fireEvent.keyDown(search, { key: 'PageDown' })
  expect(screen.getByText('#10–11 of 12')).toBeInTheDocument()
  expect(option(/#10 ship-10 Queued/)).toBeInTheDocument()
  fireEvent.keyDown(search, { key: 'Enter' })
  expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({ number: 11 }))
})

it('summarises run states and lists the queued numbers without opening the picker', () => {
  render(<ThreadRunPicker wfRun={wfRun} selected={{ name: 'entrypoint', number: 0 }} onSelect={jest.fn()} />)
  const summary = within(screen.getByRole('group', { name: 'Thread run summary' }))
  expect(summary.getByRole('button', { name: '1 queued (#10)' })).toBeInTheDocument()
  expect(summary.getByRole('button', { name: '1 failed' })).toBeInTheDocument()
  expect(summary.getByRole('button', { name: '1 archived' })).toBeInTheDocument()

  fireEvent.click(summary.getByRole('button', { name: '1 failed' }))
  expect(screen.getAllByRole('option')).toHaveLength(1)
  expect(option(/#11 notify Exception Card declined/)).toBeInTheDocument()
  expect(screen.getByRole('button', { name: '1 failed', pressed: true })).toBeInTheDocument()
})

it('finds fan-out runs by their input and failed runs by their error', () => {
  const { search } = renderPicker({ name: 'ship-7', number: 7 })
  expect(screen.getByRole('button', { name: 'Thread run #7 ship-7 Running' })).toBeInTheDocument()
  fireEvent.change(search, { target: { value: 'order-1007' } })
  expect(screen.getAllByRole('option')).toHaveLength(1)
  expect(option(/#7 ship-7 Running order-1007/)).toBeInTheDocument()
  fireEvent.change(search, { target: { value: 'declined' } })
  expect(option(/#11 notify/)).toBeInTheDocument()
})

it('shows the queue position of queued runs and jumps to the parent of the selected run', () => {
  const { onSelect, search } = renderPicker({ name: 'notify', number: 11 })
  fireEvent.change(search, { target: { value: '10' } })
  expect(option(/#10 ship-10 Queued Queue position 1 of 1/)).toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: /Parent #0 entrypoint/ }))
  expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({ number: 0 }))
})

it('says so when nothing matches', () => {
  const { search } = renderPicker()
  fireEvent.change(search, { target: { value: 'zzz' } })
  expect(screen.queryAllByRole('option')).toHaveLength(0)
  expect(screen.getByText('No matching thread runs')).toBeInTheDocument()
})
