'use client'

import { useLiveTime } from '@/app/hooks/useLiveTime'
import { DateLike, formatDuration, toDate } from '@/app/utils/dateTime'
import { cn } from '@/lib/utils'
import { LHStatus } from 'littlehorse-client/proto'
import { useRef } from 'react'

type Props = {
  startTime?: DateLike
  endTime?: DateLike
  status: LHStatus
  className?: string
}

export const LiveDuration = ({ startTime, endTime, status, className }: Props) => {
  const startValue = toDate(startTime)?.getTime()
  const endValue = toDate(endTime)?.getTime()
  const start = startValue !== undefined && Number.isFinite(startValue) ? startValue : undefined
  const end = endValue !== undefined && Number.isFinite(endValue) ? endValue : undefined
  const running = status === LHStatus.RUNNING && start !== undefined
  const now = useLiveTime(running)
  const lastObservedTime = useRef<number | null>(null)
  const previousStart = useRef(start)
  if (previousStart.current !== start) {
    previousStart.current = start
    lastObservedTime.current = null
  }
  if (running && now !== null) lastObservedTime.current = now

  // Rescued runs can still carry the previous end time.
  const until = running ? now : (end ?? lastObservedTime.current)
  const duration = start !== undefined && until !== null ? formatDuration(until - start) : '—'

  return (
    <span
      className={cn('inline-flex items-center gap-1.5 tabular-nums', className)}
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
      {running && <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-blue-500" aria-hidden />}
      {duration}
    </span>
  )
}
