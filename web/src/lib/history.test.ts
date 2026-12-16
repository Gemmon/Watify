import { describe, expect, it } from 'vitest'
import { dayLabel, groupByDay } from './history'

const local = (day: number, hour: number, month = 11, year = 2026) =>
  new Date(year, month, day, hour, 0).toISOString()

describe('history', () => {
  const now = new Date(2026, 11, 16, 9, 0)

  it('names today and yesterday, and dates the rest', () => {
    expect(dayLabel(new Date(2026, 11, 16, 0, 5), now)).toBe('Today')
    expect(dayLabel(new Date(2026, 11, 15, 23, 55), now)).toBe('Yesterday')
    // The exact punctuation depends on the ICU data, so only the parts are checked.
    const thisYear = dayLabel(new Date(2026, 11, 14, 12), now, 'en-GB')
    expect(thisYear).toMatch(/Monday.*14 December/)
    expect(thisYear).not.toContain('2026')
    expect(dayLabel(new Date(2025, 11, 31, 12), now, 'en-GB')).toMatch(
      /Wednesday.*31 December.*2025/,
    )
  })

  it('groups by local day and keeps the order', () => {
    const entries = [
      { id: 'a', played_at: local(16, 8) },
      { id: 'b', played_at: local(16, 1) },
      { id: 'c', played_at: local(15, 22) },
      { id: 'd', played_at: local(1, 10) },
    ]
    const groups = groupByDay(entries, now, 'en-GB')
    expect(groups.map((group) => group.label).slice(0, 2)).toEqual(['Today', 'Yesterday'])
    expect(groups[2]?.label).toMatch(/Tuesday.*1 December/)
    expect(groups.map((group) => group.entries.map((entry) => entry.id))).toEqual([
      ['a', 'b'],
      ['c'],
      ['d'],
    ])
  })

  it('gives nothing for no entries', () => {
    expect(groupByDay([], now)).toEqual([])
  })
})
