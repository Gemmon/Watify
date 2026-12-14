import { describe, expect, it } from 'vitest'
import { rangeAround, rangeLabel, tempoLabel, tempoOf } from './bpm-range'

describe('tempo and BPM limits', () => {
  it('reaches 10 BPM to both sides, and reads its own range back', () => {
    expect(rangeAround(128)).toEqual({ min: 118, max: 138 })
    for (const tempo of [40, 128, 220]) {
      const { min, max } = rangeAround(tempo)
      expect(tempoOf(min, max)).toBe(tempo)
    }
  })

  it('finds a tempo for any limits, and none without them', () => {
    expect(tempoOf(100, 140)).toBe(120)
    expect(tempoOf(180, undefined)).toBe(180)
    expect(tempoOf(undefined, 10)).toBe(40)
    expect(tempoOf(undefined, undefined)).toBeNull()
  })

  it('says it in words', () => {
    expect(tempoLabel(128)).toBe('128 BPM ±10')
    expect(tempoLabel(null)).toBe('Any BPM')
    expect(rangeLabel(128)).toBe('118 to 138 BPM')
  })
})
