import { describe, expect, it } from 'vitest'
import { formatCompactCount, formatTrackCount } from './track-counts'

describe('track counts', () => {
  it.each([
    [0, '0'],
    [999, '999'],
    [1000, '1k'],
    [1200, '1.2k'],
    [12000, '12k'],
    [1200000, '1.2M'],
  ])('formats %i as %s in rows', (count, label) => {
    expect(formatCompactCount(count)).toBe(label)
  })

  it('uses the full number and the appropriate unit for accessible text', () => {
    expect(formatTrackCount(1234, 'play')).toBe('1,234 plays')
    expect(formatTrackCount(1, 'like')).toBe('1 like')
  })
})
