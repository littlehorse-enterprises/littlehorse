import { renderHook } from '@testing-library/react'
import { ThreadRun, WfRun } from 'littlehorse-client/proto'
import useSWR from 'swr'
import { useThreadRunPagination } from './useThreadRunPagination'

jest.mock('swr', () => ({ __esModule: true, default: jest.fn() }))
jest.mock('@/app/actions/getArchivedThreadRun', () => ({ getArchivedThreadRun: jest.fn() }))

it('keeps real queued numbers and prefers active data once the run starts', () => {
  const thread = ThreadRun.create({ number: 65, threadSpecName: 'child' })
  jest
    .mocked(useSWR)
    .mockReturnValue({ data: [{ threadRun: thread, inactiveReason: { oneofKind: 'queued' } }] } as ReturnType<
      typeof useSWR
    >)
  const wfRun = WfRun.create({ id: { id: 'run' }, greatestThreadrunNumber: 65 })
  const { result, rerender } = renderHook(
    ({ run }) => useThreadRunPagination({ wfRun: run, page: 7, tenantId: 'tenant' }),
    {
      initialProps: { run: wfRun },
    }
  )
  expect(result.current.threadRuns).toEqual([expect.objectContaining({ number: 65, navigationState: 'Queued' })])
  rerender({ run: { ...wfRun, threadRuns: [thread] } })
  expect(result.current.threadRuns).toEqual([expect.objectContaining({ number: 65, navigationState: 'Active' })])
  expect(result.current.totalPages).toBe(7)
})

it('does not render cached runs from another page', () => {
  jest.mocked(useSWR).mockReturnValue({
    data: [{ threadRun: ThreadRun.create({ number: 5 }), inactiveReason: { oneofKind: 'archived' } }],
  } as ReturnType<typeof useSWR>)
  const { result } = renderHook(() =>
    useThreadRunPagination({
      wfRun: WfRun.create({ id: { id: 'other' }, greatestThreadrunNumber: 20 }),
      page: 2,
      tenantId: 'tenant',
    })
  )
  expect(result.current.threadRuns).toEqual([])
})
