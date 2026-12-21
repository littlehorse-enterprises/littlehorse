import { formatDuration, formatDurationMs } from './dateTime'

describe('formatDuration', () => {
  it.each([
    [null, '—'],
    [undefined, '—'],
    [Number.NaN, '—'],
    [-1, '—'],
    [0, '0ms'],
    [0.4, '<1ms'],
    [12, '12ms'],
    [999.4, '999ms'],
    [999.5, '1s'],
    [2000, '2s'],
    [8186, '8.2s'],
    [9950, '10s'],
    [24_133, '24s'],
    [59_999, '59s'],
    [65_000, '1m 5s'],
    [120_000, '2m'],
    [142_000, '2m 22s'],
    [3_600_000, '1h'],
    [7_500_000, '2h 5m'],
    [86_400_000, '1d'],
    [98_000_000, '1d 3h'],
  ] as const)('formats %s ms as %s', (ms, expected) => {
    expect(formatDuration(ms)).toBe(expected)
  })
})

describe('formatDurationMs', () => {
  it('formats sub-second durations in milliseconds', () => {
    expect(formatDurationMs(0)).toBe('0ms')
    expect(formatDurationMs(999)).toBe('999ms')
  })

  it('formats seconds', () => {
    expect(formatDurationMs(1000)).toBe('1.0s')
    expect(formatDurationMs(1500)).toBe('1.5s')
  })

  it('rolls up to minutes rather than reporting 60 seconds', () => {
    expect(formatDurationMs(59_499)).toBe('59.5s')
    expect(formatDurationMs(59_999)).toBe('1m')
    expect(formatDurationMs(60_000)).toBe('1m')
  })

  it('formats minutes and hours', () => {
    expect(formatDurationMs(90_000)).toBe('1m 30s')
    expect(formatDurationMs(120_000)).toBe('2m')
    expect(formatDurationMs(3_600_000)).toBe('1h')
    expect(formatDurationMs(5_400_000)).toBe('1h 30m')
  })
})
