'use client'

import { useCallback, useSyncExternalStore } from 'react'

// One interval shared by all subscribers.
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

/** Current time in ms, updated every second while `enabled`; null otherwise and during server rendering. */
export const useNow = (enabled: boolean): number | null => {
  const subscribe = useCallback((listener: () => void) => (enabled ? subscribeToClock(listener) : () => {}), [enabled])
  const getSnapshot = useCallback(() => (enabled ? now : null), [enabled])
  return useSyncExternalStore(subscribe, getSnapshot, () => null)
}
