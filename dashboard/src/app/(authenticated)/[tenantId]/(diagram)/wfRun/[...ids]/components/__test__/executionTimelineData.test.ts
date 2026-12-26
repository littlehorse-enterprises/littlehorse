import type { ThreadRunWithNodeRuns, WfRunResponse } from '@/app/actions/getWfRun'
import { LHStatus, NodeRun, ThreadRun, Timestamp, WfRun } from 'littlehorse-client/proto'
import {
  buildExecutionTimeline,
  buildTimelineThreads,
  failureMessage,
  isUnhandledFailure,
  liveNote,
  niceTicks,
  timelineTimestamp,
} from '../executionTimelineData'

const time = (milliseconds: number) => Timestamp.fromDate(new Date(milliseconds))
const node = (position: number, start: number, end?: number, status = LHStatus.COMPLETED) =>
  NodeRun.create({
    id: { threadRunNumber: 0, position },
    nodeName: `node-${position}`,
    threadSpecName: 'main',
    status,
    arrivalTime: time(start),
    ...(end === undefined ? {} : { endTime: time(end) }),
  })
const thread = (number: number, nodes: NodeRun[], status = LHStatus.COMPLETED): ThreadRunWithNodeRuns => ({
  ...ThreadRun.create({ number, threadSpecName: number === 0 ? 'main' : 'child', status }),
  nodeRuns: nodes,
})
const run = (threads: ThreadRunWithNodeRuns[], status = LHStatus.COMPLETED): WfRunResponse['wfRun'] => ({
  ...WfRun.create({ status, startTime: time(0), endTime: status === LHStatus.COMPLETED ? time(10_000) : undefined }),
  threadRuns: threads,
})

describe('execution timeline calculations', () => {
  it('puts concurrent threads on the same relative axis without mutating input', () => {
    const parent = [node(2, 5000, 9000), node(1, 1000, 5000)]
    const timeline = buildExecutionTimeline(run([thread(1, [node(1, 2000, 6000)]), thread(0, parent)]), 50_000)
    expect(timeline.nodes.map(entry => entry.key)).toEqual(['0:1', '0:2', '1:1'])
    expect(parent.map(entry => entry.id?.position)).toEqual([2, 1])
    expect(timeline.span).toBe(10_000)
    expect(timeline.nodes[2]).toMatchObject({ start: 2000, end: 6000, duration: 4000, kind: 'bar' })
  })

  it('extends only unfinished active nodes and respects recorded end times', () => {
    const wfRun = run(
      [
        thread(
          0,
          [node(0, 1000, undefined, LHStatus.RUNNING), node(1, 2000, 3000, LHStatus.RUNNING)],
          LHStatus.RUNNING
        ),
      ],
      LHStatus.RUNNING
    )
    const initial = buildExecutionTimeline(wfRun, 4000)
    const later = buildExecutionTimeline(wfRun, 6000)
    expect(initial.nodes[0]).toMatchObject({ live: true, duration: 3000 })
    expect(later.nodes[0].duration).toBe(5000)
    expect(later.nodes[1]).toMatchObject({ live: false, duration: 1000 })
  })

  it('does not grow halted, failed, or completed nodes with missing end times', () => {
    const wfRun = run(
      [
        thread(
          0,
          [node(0, 1000, undefined, LHStatus.HALTED), node(1, 2000, undefined, LHStatus.ERROR), node(2, 3000)],
          LHStatus.RUNNING
        ),
      ],
      LHStatus.RUNNING
    )
    expect(buildExecutionTimeline(wfRun, 999_000).nodes.map(entry => [entry.live, entry.duration, entry.kind])).toEqual(
      [
        [false, null, 'open'],
        [false, null, 'open'],
        [false, null, 'open'],
      ]
    )
    const stopped = run([thread(0, [node(0, 1000, undefined, LHStatus.RUNNING)], LHStatus.HALTED)], LHStatus.HALTED)
    expect(buildExecutionTimeline(stopped, 999_000)).toMatchObject({ live: false })
    expect(buildExecutionTimeline(stopped, 999_000).nodes[0].end).toBeNull()
  })

  it('handles missing, reversed, and zero-duration timestamps without invented timings', () => {
    const missing = NodeRun.create({ nodeName: 'missing', status: LHStatus.COMPLETED })
    const timeline = buildExecutionTimeline(run([thread(0, [missing, node(1, 3000, 2000), node(2, 4000, 4000)])]), null)
    expect(timeline.nodes[0]).toMatchObject({ kind: 'none', duration: null })
    // The server can stamp an end before arrival; that is an instant, not "unavailable".
    expect(timeline.nodes[1]).toMatchObject({ kind: 'instant', start: 3000, end: 3000, duration: 0 })
    expect(timeline.nodes[2]).toMatchObject({ kind: 'instant', duration: 0 })
  })

  it('marks waiting node types and keeps tasks as work', () => {
    const sleep = NodeRun.create({ ...node(0, 0, 1000), nodeType: { oneofKind: 'sleep', sleep: { matured: true } } })
    const task = NodeRun.create({ ...node(1, 1000, 2000), nodeType: { oneofKind: 'task', task: {} } })
    const timeline = buildExecutionTimeline(run([thread(0, [sleep, task])]), null)
    expect(timeline.nodes.map(entry => [entry.type, entry.waiting])).toEqual([
      ['sleep', true],
      ['task', false],
    ])
  })

  it('uses epoch-zero timestamps and retains sub-millisecond precision', () => {
    expect(timelineTimestamp({ seconds: '0', nanos: 0 })).toBe(0)
    expect(timelineTimestamp({ seconds: '0', nanos: 500_000 })).toBe(0.5)
    expect(timelineTimestamp(undefined)).toBeNull()
    expect(timelineTimestamp({ seconds: 'invalid', nanos: 0 })).toBeNull()
    expect(timelineTimestamp({ seconds: '0', nanos: -1 })).toBeNull()
    expect(timelineTimestamp({ seconds: '0', nanos: 1_000_000_000 })).toBeNull()
    expect(timelineTimestamp({ seconds: '9007199254740991', nanos: 0 })).toBeNull()
  })

  it('summarizes parallel thread spans on their shared workflow axis', () => {
    const parent = thread(0, [node(0, 0, 10_000)])
    const firstChild = thread(1, [node(0, 2000, 6000)])
    const secondChild = thread(2, [node(0, 2000, 9000)])
    const wfRun = run([parent, firstChild, secondChild])
    const threads = buildTimelineThreads(wfRun, buildExecutionTimeline(wfRun, null))
    expect(threads.map(lane => [lane.thread.number, lane.start, lane.end, lane.duration])).toEqual([
      [0, 0, 10_000, 10_000],
      [1, 2000, 6000, 4000],
      [2, 2000, 9000, 7000],
    ])
    expect(threads[1].nodes).toHaveLength(1)
  })

  it('ends a finished entrypoint thread with the WfRun when the thread has no end time', () => {
    const wfRun = {
      ...run([thread(0, [node(0, 13, undefined, LHStatus.ERROR)], LHStatus.ERROR)]),
      status: LHStatus.ERROR,
    }
    wfRun.endTime = time(65)
    const [entrypoint] = buildTimelineThreads(wfRun, buildExecutionTimeline(wfRun, null))
    expect(entrypoint).toMatchObject({ start: 13, end: 65, duration: 52, live: false, ended: true })
  })

  it('treats a rescued run as live even though the server kept its old end time', () => {
    const wfRun = run(
      [thread(0, [node(0, 0, 20, LHStatus.ERROR), node(1, 9700, undefined, LHStatus.RUNNING)], LHStatus.RUNNING)],
      LHStatus.RUNNING
    )
    wfRun.endTime = time(20)
    const timeline = buildExecutionTimeline(wfRun, 12_000)
    expect(timeline).toMatchObject({ live: true, end: 12_000 })
    expect(timeline.nodes[1]).toMatchObject({ live: true, duration: 2300 })
    expect(buildTimelineThreads(wfRun, timeline)[0]).toMatchObject({ live: true, end: 12_000, duration: 12_000 })
  })

  it('never lets a slow browser clock end a live step before the server recorded it', () => {
    const wfRun = run([thread(0, [node(0, 5000, undefined, LHStatus.RUNNING)], LHStatus.RUNNING)], LHStatus.RUNNING)
    const timeline = buildExecutionTimeline(wfRun, 3000)
    expect(timeline.now).toBe(5000)
    expect(timeline.nodes[0]).toMatchObject({ live: true, kind: 'instant', end: 5000 })
  })

  it('does not invent an end for failed or halted threads without one', () => {
    const halted = thread(1, [node(0, 2000, 2500), node(1, 2600, undefined, LHStatus.HALTED)], LHStatus.HALTED)
    const wfRun = run([thread(0, [node(0, 0, 10_000)]), halted])
    const [, child] = buildTimelineThreads(wfRun, buildExecutionTimeline(wfRun, null))
    expect(child).toMatchObject({ start: 2000, end: 2600, duration: null, ended: false, live: false })
  })

  it('keeps a thread span around its own steps when its recorded end comes too early', () => {
    const early = { ...thread(1, [node(0, 1000, 3000)]), endTime: time(2500) }
    const wfRun = run([thread(0, [node(0, 0, 10_000)]), early])
    const [, child] = buildTimelineThreads(wfRun, buildExecutionTimeline(wfRun, null))
    expect(child).toMatchObject({ end: 3000, duration: 2000, ended: true })
  })

  it('ends a failed step when its handler started, since the server records no end for it', () => {
    const failed = node(1, 100, undefined, LHStatus.ERROR)
    failed.failures = [
      { failureName: 'TIMEOUT', message: 'timed out', wasProperlyHandled: true, failureHandlerThreadrunId: 1 },
    ]
    const handler = { ...thread(1, [node(1, 3100, 3500)]), startTime: time(3100) }
    const [step] = buildExecutionTimeline(run([thread(0, [failed, node(2, 3500, 3700)]), handler]), null).nodes
    expect(step).toMatchObject({ kind: 'bar', end: 3100, duration: 3000, handled: true })
  })

  it('ends the last failed step of the entrypoint with the run, but not one that was rescued', () => {
    const wfRun = {
      ...run([thread(0, [node(1, 100, undefined, LHStatus.ERROR)], LHStatus.ERROR)], LHStatus.ERROR),
      endTime: time(4900),
    }
    expect(buildExecutionTimeline(wfRun, null).nodes[0]).toMatchObject({ kind: 'bar', end: 4900 })
    wfRun.threadRuns[0].nodeRuns.push(node(2, 4000, undefined, LHStatus.ERROR))
    expect(buildExecutionTimeline(wfRun, null).nodes.map(entry => entry.end)).toEqual([null, 4900])
  })

  it.each([
    ['ends a child failure when the waiting parent started a handler', 7, 693],
    ['leaves it open when the parent only reached its wait after the failure', 692, null],
  ])('%s', (_, arrival, end) => {
    const wait = node(1, arrival, 1583)
    wait.nodeType = {
      oneofKind: 'waitForThreads',
      waitForThreads: {
        threads: [{ threadRunNumber: 1, threadStatus: LHStatus.ERROR, waitingStatus: 2, failureHandlerThreadRunId: 2 }],
      },
    }
    const wfRun = run([
      { ...thread(0, [wait]), handledFailedChildren: [1] },
      { ...thread(1, [node(1, 7, undefined, LHStatus.ERROR)], LHStatus.ERROR), parentThreadId: 0 },
      { ...thread(2, []), startTime: time(693) },
    ])
    const step = buildExecutionTimeline(wfRun, null).nodes[1]
    expect(step).toMatchObject({ end, handled: true })
    expect(isUnhandledFailure(step)).toBe(false)
  })

  it('ignores the old end time of a run that was rescued and then halted', () => {
    const wfRun = {
      ...run([thread(0, [node(1, 5000, undefined, LHStatus.HALTED)], LHStatus.HALTED)], LHStatus.HALTED),
      endTime: time(1100),
    }
    const [entrypoint] = buildTimelineThreads(wfRun, buildExecutionTimeline(wfRun, null))
    expect(entrypoint).toMatchObject({ duration: null, ended: false })
  })

  it('handles an empty run', () => {
    const empty = buildExecutionTimeline({ ...WfRun.create({ status: LHStatus.STARTING }), threadRuns: [] }, null)
    expect(empty).toMatchObject({ nodes: [], start: null, end: null, span: 1 })
  })

  it('picks round ticks that fit the width and leaves room for the now pill', () => {
    expect(niceTicks(8160, 994)).toEqual([0, 2000, 4000, 6000, 8000])
    expect(niceTicks(24_133, 994)).toEqual([0, 5000, 10_000, 15_000, 20_000])
    expect(niceTicks(65, 994)).toEqual([0, 10, 20, 30, 40, 50, 60])
    expect(niceTicks(11_300, 264)).toEqual([0, 5000, 10_000])
    expect(niceTicks(1000, 120).length).toBeGreaterThanOrEqual(3)
    expect(niceTicks(8160, 596)).toEqual([0, 2000, 4000, 6000, 8000])
    expect(niceTicks(141_000, 882, true)).toEqual([0, 30_000, 60_000, 90_000, 120_000])
    expect(niceTicks(120_000, 882, true)).toEqual([0, 30_000, 60_000, 90_000])
    expect(niceTicks(60 * 86_400_000, 994)[1]).toBe(2 * 604_800_000)
  })

  it('describes what a live step is waiting on from its payload', () => {
    const live = { live: true } as const
    const base = buildExecutionTimeline(run([thread(0, [node(0, 0, 1)])]), null).nodes[0]
    const withType = (nodeType: NodeRun['nodeType']) => ({ ...base, ...live, nodeRun: { ...base.nodeRun, nodeType } })
    expect(
      liveNote(withType({ oneofKind: 'sleep', sleep: { matured: false, maturationTime: time(3_600_000) } }), 60_000)
    ).toBe('wakes in 59m')
    expect(
      liveNote(
        withType({
          oneofKind: 'externalEvent',
          externalEvent: {
            timedOut: false,
            maskCorrelationKey: false,
            externalEventDefId: { name: 'manager-approval' },
          },
        }),
        0
      )
    ).toBe('awaiting manager-approval')
    expect(
      liveNote(
        withType({
          oneofKind: 'waitForThreads',
          waitForThreads: {
            threads: [
              { threadRunNumber: 1, threadStatus: LHStatus.RUNNING, waitingStatus: 0 },
              { threadRunNumber: 2, threadStatus: LHStatus.COMPLETED, waitingStatus: 2 },
              { threadRunNumber: 3, threadStatus: LHStatus.HALTED, waitingStatus: 0 },
              { threadRunNumber: 4, threadStatus: LHStatus.ERROR, waitingStatus: 1 },
            ],
          },
        }),
        0
      )
    ).toBe('3 of 4 threads left')
    expect(liveNote(withType({ oneofKind: 'userTask', userTask: {} }), 0, 'approve-order')).toBe(
      'awaiting approve-order'
    )
    expect(liveNote({ ...base, live: false }, 0)).toBeNull()
  })

  it('reports the failure that nothing handled when an earlier one was', () => {
    const failed = NodeRun.create({
      status: LHStatus.ERROR,
      errorMessage: 'timed out',
      failures: [
        { failureName: 'TIMEOUT', message: 'timed out', wasProperlyHandled: true },
        { failureName: 'VAR_SUB_ERROR', message: 'bad edge', wasProperlyHandled: false },
      ],
    })
    expect(failureMessage(failed)).toBe('bad edge')
  })

  it('shortens failure messages to their first line', () => {
    const failed = NodeRun.create({ status: LHStatus.ERROR, errorMessage: `Traceback\n  at ${'x'.repeat(10)}` })
    expect(failureMessage(failed)).toBe('Traceback')
    expect(failureMessage(NodeRun.create({ status: LHStatus.ERROR, errorMessage: 'y'.repeat(80) }))).toHaveLength(60)
    expect(failureMessage(NodeRun.create({ status: LHStatus.EXCEPTION }))).toBe('exception')
  })
})
