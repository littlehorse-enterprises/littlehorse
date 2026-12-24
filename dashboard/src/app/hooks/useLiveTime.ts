'use client'

import { useCallback, useSyncExternalStore } from 'react'

const listeners = new Set<() => void>()
let now = Date.now()
let interval: ReturnType<typeof setInterval> | undefined

const subscribeToClock = (listener: () => void) => {
  listeners.add(listener)
  if (!interval) {
    now = Date.now()
    interval = setInterval(() => {
      now = Date.now()
      listeners.forEach(notify => notify())
    }, 1000)
  }

  return () => {
    listeners.delete(listener)
    if (listeners.size === 0 && interval) {
      clearInterval(interval)
      interval = undefined
    }
  }
}

// All live durations share one timer, even in a table with hundreds of rows.
export const useLiveTime = (enabled: boolean): number | null => {
  const subscribe = useCallback((listener: () => void) => (enabled ? subscribeToClock(listener) : () => {}), [enabled])
  const getSnapshot = useCallback(() => (enabled ? now : null), [enabled])
  return useSyncExternalStore(subscribe, getSnapshot, () => null)
}
