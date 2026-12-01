import { LHStatus, ThreadRun, ThreadType, WfRun } from 'littlehorse-client/proto'
import { NavigableThreadRun } from '../../hooks/useThreadRunPagination'
import { formatNumberRanges, getFacets, getInputPreview, getRunDetail } from '../threadRunContext'

jest.mock('@/app/actions/getArchivedThreadRun', () => ({ getArchivedThreadRun: jest.fn() }))

const run = (number: number, status = LHStatus.RUNNING, extra: Partial<ThreadRun> = {}) =>
  ThreadRun.create({ number, threadSpecName: 'process-order', status, ...extra })

const wfRun = WfRun.create({
  id: { id: 'run' },
  greatestThreadrunNumber: 7,
  threadRunQueue: [6, 7],
  threadRuns: [run(0), run(2, LHStatus.EXCEPTION), run(3, LHStatus.HALTED), run(4), run(5, LHStatus.COMPLETED)],
})

it('groups every number by state using only the WfRun', () => {
  expect(Object.fromEntries(getFacets(wfRun).map(facet => [facet.key, facet.numbers]))).toEqual({
    all: [0, 1, 2, 3, 4, 5, 6, 7],
    failed: [2],
    running: [0, 4],
    halted: [3],
    completed: [5],
    queued: [6, 7],
    archived: [1],
  })
})

it('counts an archived run enriched into the WfRun as archived and hides empty states', () => {
  const enriched = { ...run(1, LHStatus.COMPLETED), isArchived: true }
  const facets = getFacets({ ...wfRun, threadRunQueue: [], greatestThreadrunNumber: 1, threadRuns: [run(0), enriched] })
  expect(facets.map(facet => [facet.key, facet.numbers])).toEqual([
    ['all', [0, 1]],
    ['running', [0]],
    ['archived', [1]],
  ])
})

it('compresses queued numbers into ranges', () => {
  expect(formatNumberRanges([65, 66, 67, 70])).toBe('#65–67, #70')
  expect(formatNumberRanges([1, 3, 5, 7])).toBe('#1, #3, #5, …')
})

it('previews queued inputs and skips node outputs of started runs', () => {
  const str = (value: string) => ({ value: { oneofKind: 'str' as const, str: value } })
  const queued: NavigableThreadRun = { ...run(6), navigationState: 'Queued', inputVars: { INPUT: str('order-6') } }
  expect(getInputPreview(queued, wfRun)).toBe('order-6')
  expect(getRunDetail(queued, wfRun)).toBe('Queue position 1 of 2')

  const variable = (name: string, threadRunNumber: number, wfRunId = 'run') => ({
    id: { wfRunId: { id: wfRunId }, threadRunNumber, name },
    value: str(name),
    masked: false,
  })
  const variables = [
    variable('region', 4),
    variable('1-task-TASK', 4),
    variable('other', 5),
    variable('parent', 4, 'x'),
  ]
  expect(getInputPreview({ ...run(4), navigationState: 'Active' }, wfRun, variables)).toBe('region=region')
})

it('explains failures and handler origins', () => {
  const handler = run(3, LHStatus.EXCEPTION, {
    type: ThreadType.FAILURE_HANDLER,
    failureBeingHandled: { threadRunNumber: 2, nodeRunPosition: 1, failureNumber: 0 },
    errorMessage: 'boom',
  })
  expect(getRunDetail({ ...handler, navigationState: 'Active' }, wfRun)).toBe('Failure handler for #2 · boom')
})
