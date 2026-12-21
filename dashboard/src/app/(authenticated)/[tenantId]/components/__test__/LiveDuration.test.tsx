import { act, render, screen } from '@testing-library/react'
import { LHStatus, Timestamp } from 'littlehorse-client/proto'
import { LiveDuration } from '../LiveDuration'

const startTime = Timestamp.fromDate(new Date('2026-07-15T12:00:00Z'))

beforeEach(() => {
  jest.useFakeTimers()
  jest.setSystemTime(new Date('2026-07-15T12:00:10Z'))
})

afterEach(() => {
  jest.useRealTimers()
})

test('increments a running workflow duration without fetching data', () => {
  render(<LiveDuration startTime={startTime} status={LHStatus.RUNNING} />)
  expect(screen.getByText('10s')).toBeInTheDocument()
  act(() => jest.advanceTimersByTime(2000))
  expect(screen.getByText('12s')).toBeInTheDocument()
})

test('all running rows share a single timer and release it when unmounted', () => {
  const { unmount } = render(
    <>
      <LiveDuration startTime={startTime} status={LHStatus.RUNNING} />
      <LiveDuration startTime={startTime} status={LHStatus.RUNNING} />
    </>
  )
  expect(jest.getTimerCount()).toBe(1)
  act(() => jest.advanceTimersByTime(1000))
  expect(screen.getAllByText('11s')).toHaveLength(2)
  unmount()
  expect(jest.getTimerCount()).toBe(0)
})

test('settles on the server end time and stops ticking when a run completes', () => {
  const { rerender } = render(<LiveDuration startTime={startTime} status={LHStatus.RUNNING} />)
  act(() => jest.advanceTimersByTime(2000))
  rerender(
    <LiveDuration
      startTime={startTime}
      endTime={Timestamp.fromDate(new Date('2026-07-15T12:00:11Z'))}
      status={LHStatus.COMPLETED}
    />
  )
  expect(screen.getByText('11s')).toBeInTheDocument()
  expect(jest.getTimerCount()).toBe(0)
  act(() => jest.advanceTimersByTime(10000))
  expect(screen.getByText('11s')).toBeInTheDocument()
})

test.each([LHStatus.HALTED, LHStatus.HALTING, LHStatus.ERROR, LHStatus.EXCEPTION])(
  'freezes the last observed elapsed time for paused status %s without an end time',
  status => {
    const { rerender } = render(<LiveDuration startTime={startTime} status={LHStatus.RUNNING} />)
    act(() => jest.advanceTimersByTime(1000))
    rerender(<LiveDuration startTime={startTime} status={status} />)
    act(() => jest.advanceTimersByTime(10000))
    expect(screen.getByText('11s')).toHaveAttribute('title', 'Paused at the last observed elapsed time')
    expect(jest.getTimerCount()).toBe(0)
  }
)

test('terminal rows use their timestamps and do not start a timer', () => {
  render(
    <LiveDuration
      startTime={startTime}
      endTime={Timestamp.fromDate(new Date('2026-07-15T12:01:05Z'))}
      status={LHStatus.COMPLETED}
    />
  )
  expect(screen.getByText('1m 5s')).toBeInTheDocument()
  expect(jest.getTimerCount()).toBe(0)
})

test('missing or invalid timestamps do not display a fabricated elapsed time', () => {
  const { rerender } = render(<LiveDuration status={LHStatus.RUNNING} />)
  expect(screen.getByText('—')).toBeInTheDocument()
  expect(jest.getTimerCount()).toBe(0)
  rerender(<LiveDuration startTime="not-a-timestamp" status={LHStatus.RUNNING} />)
  expect(screen.getByText('—')).toBeInTheDocument()
  rerender(<LiveDuration startTime={startTime} status={LHStatus.HALTED} />)
  expect(screen.getByText('—')).toHaveAttribute('title', 'Duration is unavailable without a recorded end time')
})

test('resuming a paused run shows the current elapsed time again', () => {
  const { rerender } = render(<LiveDuration startTime={startTime} status={LHStatus.RUNNING} />)
  rerender(<LiveDuration startTime={startTime} status={LHStatus.HALTED} />)
  act(() => jest.advanceTimersByTime(5000))
  rerender(<LiveDuration startTime={startTime} status={LHStatus.RUNNING} />)
  expect(screen.getByText('15s')).toBeInTheDocument()
})

test('keeps ticking after rescue even if the previous end time remains', () => {
  render(
    <LiveDuration
      startTime={startTime}
      endTime={Timestamp.fromDate(new Date('2026-07-15T12:00:01Z'))}
      status={LHStatus.RUNNING}
    />
  )
  act(() => jest.advanceTimersByTime(2000))
  expect(screen.getByText('12s')).toBeInTheDocument()
})
