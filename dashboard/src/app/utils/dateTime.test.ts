import { formatDurationMs } from './dateTime'

describe('formatDurationMs', () => {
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
    [1500, '1.5s'],
    [2000, '2s'],
    [8186, '8.2s'],
    [9950, '10s'],
    [24_133, '24s'],
    [59_999, '59s'],
    [65_000, '1m 5s'],
    [120_000, '2m'],
    [142_000, '2m 22s'],
    [3_570_000, '59m 30s'],
    [3_600_000, '1h'],
    [7_500_000, '2h 5m'],
    [86_400_000, '1d'],
    [98_000_000, '1d 3h'],
  ] as const)('formats %s ms as %s', (ms, expected) => {
    expect(formatDurationMs(ms)).toBe(expected)
  })
})
