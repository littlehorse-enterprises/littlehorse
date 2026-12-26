'use client'

import { useNow } from '@/app/hooks/useNow'
import { DateLike, formatDurationMs, hasEnded, toDate } from '@/app/utils'
import { LHStatus } from 'littlehorse-client/proto'
import { FC, useRef } from 'react'

type Props = { startTime?: DateLike; endTime?: DateLike; status: LHStatus }

export const WfRunDuration: FC<Props> = ({ startTime, endTime, status }) => {
  const startValue = toDate(startTime)?.getTime()
  const endValue = toDate(endTime)?.getTime()
  const start = startValue !== undefined && Number.isFinite(startValue) ? startValue : undefined
  // Rescued runs can still carry the previous end time.
  const end = hasEnded(status) && endValue !== undefined && Number.isFinite(endValue) ? endValue : undefined
  const running = status === LHStatus.RUNNING && start !== undefined
  const now = useNow(running)
  const lastObservedTime = useRef<number | null>(null)
  const previousStart = useRef(start)
  if (previousStart.current !== start) {
    previousStart.current = start
    lastObservedTime.current = null
  }
  if (running && now !== null) lastObservedTime.current = now

  const until = running ? now : (end ?? lastObservedTime.current)
  const duration = start !== undefined && until !== null ? formatDurationMs(Math.max(0, until - start)) : '—'

  return (
    <span
      className="tabular-nums"
      title={
        running
          ? 'Elapsed time updates every second'
          : duration === '—'
            ? 'Duration is unavailable without a recorded end time'
            : end === undefined
              ? 'Paused at the last observed elapsed time'
              : 'Total elapsed time'
      }
    >
      {duration}
    </span>
  )
}
