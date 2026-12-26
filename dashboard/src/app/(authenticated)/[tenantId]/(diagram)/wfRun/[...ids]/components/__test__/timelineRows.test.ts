import type { ThreadRunWithNodeRuns, WfRunResponse } from '@/app/actions/getWfRun'
import { LHStatus, NodeRun, ThreadRun, Timestamp, WfRun } from 'littlehorse-client/proto'
import {
  buildTimelineModel,
  buildTimelineRows,
  revealNode,
  revealThread,
  type TimelineRow,
  type TimelineRowState,
} from '../timelineRows'
import live from './fixtures/live.json'
import recovered from './fixtures/recovered.json'

// Real lhctl output: a handled task error with a failure handler thread, and a live for-each.
const fromLhctl = ({ wfRun, nodeRuns }: { wfRun: unknown; nodeRuns: unknown[] }): WfRunResponse['wfRun'] => {
  const run = WfRun.fromJson(wfRun as never, { ignoreUnknownFields: true })
  const parsed = nodeRuns.map(json => NodeRun.fromJson(json as never, { ignoreUnknownFields: true }))
  return {
    ...run,
    threadRuns: run.threadRuns.map(thread => ({
      ...thread,
      nodeRuns: parsed.filter(nodeRun => nodeRun.id?.threadRunNumber === thread.number),
    })),
  }
}

const time = (milliseconds: number) => Timestamp.fromDate(new Date(milliseconds))
const state = (overrides: Partial<TimelineRowState> = {}): TimelineRowState => ({
  expanded: {},
  pages: {},
  failuresOnly: false,
  search: '',
  selectedKey: null,
  ...overrides,
})
const labels = (rows: TimelineRow[]) =>
  rows.map(row =>
    row.kind === 'thread'
      ? `${'  '.repeat(row.depth)}${row.thread.thread.threadSpecName} #${row.thread.thread.number}`
      : row.kind === 'step'
        ? `${'  '.repeat(row.depth)}${row.node.nodeRun.nodeName}`
        : `${'  '.repeat(row.depth)}more ${row.reveal}/${row.hidden}`
  )

const step = (
  thread: number,
  position: number,
  name: string,
  start: number,
  end: number,
  extra: Partial<NodeRun> = {}
) =>
  NodeRun.create({
    id: { threadRunNumber: thread, position },
    nodeName: name,
    threadSpecName: thread === 0 ? 'entrypoint' : 'child',
    status: LHStatus.COMPLETED,
    arrivalTime: time(start),
    endTime: time(end),
    ...extra,
  })
const childThread = (number: number, duration: number, status = LHStatus.COMPLETED): ThreadRunWithNodeRuns => ({
  ...ThreadRun.create({
    number,
    threadSpecName: 'child',
    status,
    parentThreadId: 0,
    startTime: time(10),
    endTime: time(10 + duration),
  }),
  nodeRuns: [step(number, 1, 'work', 10, 10 + duration, { status })],
})
const fanOut = (durations: number[], statuses: LHStatus[] = []): WfRunResponse['wfRun'] => {
  const children = durations.map((duration, index) => childThread(index + 1, duration, statuses[index]))
  return {
    ...WfRun.create({
      status: LHStatus.COMPLETED,
      startTime: time(0),
      endTime: time(100_000),
      greatestThreadrunNumber: children.length,
    }),
    threadRuns: [
      {
        ...ThreadRun.create({
          number: 0,
          threadSpecName: 'entrypoint',
          status: LHStatus.COMPLETED,
          startTime: time(0),
          endTime: time(100_000),
        }),
        nodeRuns: [
          step(0, 0, '0-entrypoint', 0, 0, { nodeType: { oneofKind: 'entrypoint', entrypoint: {} } }),
          step(0, 1, '1-dispatch', 5, 5, {
            nodeType: {
              oneofKind: 'startMultipleThreads',
              startMultipleThreads: { threadSpecName: 'child', childThreadIds: children.map(c => c.number) },
            },
          }),
          step(0, 2, '2-exit', 99_000, 99_000, { nodeType: { oneofKind: 'exit', exit: {} } }),
        ],
      },
      ...children,
    ],
  }
}

describe('timeline rows', () => {
  it('nests a failure handler under the step that failed and hides structural steps', () => {
    const model = buildTimelineModel(fromLhctl(recovered), null)
    expect(model.anchors.get(1)).toBe('0:2')
    expect(model.children.get('0:2')).toEqual([1])
    expect(labels(buildTimelineRows(model, state()))).toEqual([
      'entrypoint #0',
      '  1-reserve-stock',
      '  2-charge-card',
      '    refund-payment #1',
      '  3-manager-approval',
      '  4-settle',
      '  5-ship-order',
    ])
    expect(model.failureCount).toBe(1)
  })

  it('lists a small for-each as thread rows and keeps every child collapsed', () => {
    const model = buildTimelineModel(fromLhctl(live), Date.parse('2026-10-20T08:28:51Z'))
    const rows = buildTimelineRows(model, state())
    expect(labels(rows)).toEqual([
      'entrypoint #0',
      '  1-validate-order',
      '  2-dispatch-items',
      '    fulfill-item #1',
      '    fulfill-item #2',
      '    fulfill-item #3',
      '  3-await-fulfillment',
    ])
    const children = rows.filter(row => row.kind === 'thread' && row.thread.thread.number > 0)
    expect(children.every(row => row.kind === 'thread' && !row.expanded)).toBe(true)
    expect(model.timeline.live).toBe(true)
  })

  it('folds six or more children into one group that names the straggler', () => {
    const model = buildTimelineModel(fanOut([1000, 5000, 3000, 5000, 2000, 4000]), null)
    const rows = buildTimelineRows(model, state())
    expect(labels(rows)).toEqual(['entrypoint #0', '  1-dispatch'])
    const group = rows[1].kind === 'step' ? rows[1].group : null
    expect(group).toMatchObject({ spec: 'child', worst: LHStatus.COMPLETED, start: 10, end: 5010 })
    expect(group?.slowest).toEqual({ thread: 2, duration: 5000 })
    expect(group?.fastest).toEqual({ thread: 1, duration: 1000 })
    expect(labels(buildTimelineRows(model, state({ expanded: { '0:1': true } })))).toHaveLength(8)
  })

  it('leaves running threads out of the fastest and median', () => {
    const wfRun = fanOut([5000, 7000, 9000, 8000, 6000, 1])
    wfRun.status = LHStatus.RUNNING
    wfRun.threadRuns[6] = { ...wfRun.threadRuns[6], status: LHStatus.RUNNING, endTime: undefined, nodeRuns: [] }
    const [, row] = buildTimelineRows(buildTimelineModel(wfRun, 20_000), state())
    expect(row.kind === 'step' && row.group).toMatchObject({
      live: true,
      fastest: { thread: 1, duration: 5000 },
      median: { thread: 2, duration: 7000 },
      slowest: { thread: 6 },
    })
  })

  it('counts archived threads of a for-each and does not rank the ones that are left', () => {
    const wfRun = fanOut([1, 2, 3, 4, 5, 6, 7, 8])
    wfRun.threadRuns.splice(7)
    const [, partial] = buildTimelineRows(buildTimelineModel(wfRun, null), state())
    expect(partial).toMatchObject({ childCount: 8, group: { fastest: undefined, slowest: undefined } })
    wfRun.threadRuns.splice(1)
    const [, archived] = buildTimelineRows(buildTimelineModel(wfRun, null), state())
    expect(archived).toMatchObject({ childCount: 8, childThreads: [], group: null })
  })

  it('shows the failure of a run the server stopped, which it leaves on a halted step', () => {
    const wfRun = fanOut([])
    wfRun.status = wfRun.threadRuns[0].status = LHStatus.ERROR
    wfRun.threadRuns[0].nodeRuns[2].status = LHStatus.HALTING
    wfRun.threadRuns[0].nodeRuns[2].failures = [
      { failureName: 'INTERNAL_ERROR', message: 'Too many steps', wasProperlyHandled: false },
    ]
    const model = buildTimelineModel(wfRun, null)
    expect(model.failureCount).toBe(1)
    expect(labels(buildTimelineRows(model, state({ failuresOnly: true })))).toEqual(['entrypoint #0', '  2-exit'])
  })

  it('reveals a thread under a step the user collapsed', () => {
    const model = buildTimelineModel(fromLhctl(recovered), null)
    expect(labels(buildTimelineRows(model, state({ expanded: { '0:2': false } })))).not.toContain(
      '    refund-payment #1'
    )
    expect(revealThread(model, 1).expand).toEqual(['0:2', 't:0'])
  })

  it('keeps failed children visible under a collapsed group and opens them', () => {
    const statuses = [LHStatus.COMPLETED, LHStatus.COMPLETED, LHStatus.ERROR]
    const model = buildTimelineModel(fanOut([1, 2, 3, 4, 5, 6], statuses), null)
    const rows = buildTimelineRows(model, state())
    expect(labels(rows)).toEqual(['entrypoint #0', '  1-dispatch', '    child #3', '      work'])
    expect(rows[1].kind === 'step' && rows[1].group?.worst).toBe(LHStatus.ERROR)
  })

  it('pages large groups fifty at a time', () => {
    const model = buildTimelineModel(fanOut(Array.from({ length: 60 }, (_, i) => i + 1)), null)
    const rows = buildTimelineRows(model, state({ expanded: { '0:1': true } }))
    expect(rows.filter(row => row.kind === 'thread')).toHaveLength(51)
    expect(rows[rows.length - 1]).toMatchObject({ kind: 'more', reveal: 10, hidden: 10, parentKey: '0:1' })
    const all = buildTimelineRows(model, state({ expanded: { '0:1': true }, pages: { '0:1': 1 } }))
    expect(all.filter(row => row.kind === 'thread')).toHaveLength(61)
  })

  it('shows the start and the end of very long threads', () => {
    const nodeRuns = Array.from({ length: 501 }, (_, position) =>
      step(0, position, `step-${position}`, position, position + 1)
    )
    const wfRun = {
      ...WfRun.create({ status: LHStatus.COMPLETED, startTime: time(0), endTime: time(600) }),
      threadRuns: [
        { ...ThreadRun.create({ number: 0, threadSpecName: 'entrypoint', status: LHStatus.COMPLETED }), nodeRuns },
      ],
    }
    const model = buildTimelineModel(wfRun, null)
    const rows = buildTimelineRows(model, state())
    expect(rows).toHaveLength(1 + 100 + 1 + 100)
    expect(rows[101]).toMatchObject({ kind: 'more', reveal: 200, hidden: 301, parentKey: 't:0' })
    expect(labels(rows).slice(-1)).toEqual(['  step-500'])
    expect(buildTimelineRows(model, state({ pages: { 't:0': 1 } }))[301]).toMatchObject({ kind: 'more', hidden: 101 })
  })

  it('filters to failures and search matches while keeping their ancestors', () => {
    const model = buildTimelineModel(fanOut([1, 2, 3, 4, 5, 6], [LHStatus.COMPLETED, LHStatus.EXCEPTION]), null)
    expect(labels(buildTimelineRows(model, state({ failuresOnly: true })))).toEqual([
      'entrypoint #0',
      '  1-dispatch',
      '    child #2',
      '      work',
    ])
    expect(labels(buildTimelineRows(model, state({ search: '#5' })))).toEqual([
      'entrypoint #0',
      '  1-dispatch',
      '    child #5',
      '      work',
    ])
    expect(buildTimelineRows(model, state({ search: 'nothing-matches' }))).toEqual([])
  })

  it('filters a failed thread down to its failed steps, as a fixed view that cannot be toggled', () => {
    const wfRun = fanOut([1])
    wfRun.status = LHStatus.ERROR
    wfRun.threadRuns[0].status = LHStatus.ERROR
    wfRun.threadRuns[0].nodeRuns.push(step(0, 3, '3-charge', 50, 60, { status: LHStatus.ERROR }))
    const rows = buildTimelineRows(buildTimelineModel(wfRun, null), state({ failuresOnly: true }))
    expect(labels(rows)).toEqual(['entrypoint #0', '  3-charge'])
    expect(rows.every(row => row.kind !== 'more' && !row.expandable)).toBe(true)
  })

  it('reveals a selected NodeRun inside a paged group', () => {
    const model = buildTimelineModel(fanOut(Array.from({ length: 60 }, (_, i) => i + 1)), null)
    expect(revealNode(model, '55:1')).toEqual({ expand: ['t:55', '0:1', 't:0'], pages: { '0:1': 1 } })
    const rows = buildTimelineRows(model, state({ selectedKey: '0:0' }))
    expect(labels(rows)).toContain('  0-entrypoint')
  })

  it('reveals a step hidden in the middle of a long thread, and a thread inside a group', () => {
    const nodeRuns = Array.from({ length: 501 }, (_, position) =>
      step(0, position, `step-${position}`, position, position + 1)
    )
    const wfRun = {
      ...WfRun.create({ status: LHStatus.COMPLETED, startTime: time(0), endTime: time(600) }),
      threadRuns: [
        { ...ThreadRun.create({ number: 0, threadSpecName: 'entrypoint', status: LHStatus.COMPLETED }), nodeRuns },
      ],
    }
    const model = buildTimelineModel(wfRun, null)
    expect(revealNode(model, '0:250').pages).toEqual({ 't:0': 1 })
    expect(revealNode(model, '0:450').pages).toEqual({})
    const rows = buildTimelineRows(model, state({ pages: revealNode(model, '0:250').pages }))
    expect(labels(rows)).toContain('  step-250')

    const fan = buildTimelineModel(fanOut(Array.from({ length: 60 }, (_, i) => i + 1)), null)
    expect(revealThread(fan, 55)).toEqual({ expand: ['0:1', 't:0'], pages: { '0:1': 1 } })
  })

  it('anchors unlinked child threads by parent and start time, and keeps true orphans at the top', () => {
    const wfRun = fanOut([1])
    wfRun.threadRuns[0].nodeRuns[1].nodeType = { oneofKind: 'task', task: {} }
    wfRun.threadRuns.push({
      ...ThreadRun.create({ number: 9, threadSpecName: 'stray', status: LHStatus.COMPLETED, parentThreadId: 42 }),
      nodeRuns: [],
    })
    const model = buildTimelineModel(wfRun, null)
    expect(model.anchors.get(1)).toBe('0:1')
    expect(model.orphans).toEqual([9])
  })
})

it('bounds a collapsed fan-out even if all 10,000 children fail', () => {
  const model = buildTimelineModel(fanOut(Array(10000).fill(2), Array(10000).fill(LHStatus.ERROR)), null)
  for (const failuresOnly of [true, false]) {
    const rows = buildTimelineRows(model, state({ failuresOnly }))
    expect(rows).toHaveLength(103)
    expect(rows.at(-1)).toMatchObject({ kind: 'more', hidden: 9950 })
  }
})
