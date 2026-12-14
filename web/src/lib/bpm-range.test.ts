import { describe, expect, it } from 'vitest'
import { bpmLabel, rangeAround, tempoLabel, tempoOf } from './bpm-range'

describe('tempo and BPM limits', () => {
  it('reaches 10 BPM to both sides, and reads its own range back', () => {
    expect(rangeAround(128)).toEqual({ min: 118, max: 138 })
    for (const tempo of [40, 128, 220]) expect(tempoOf(rangeAround(tempo))).toBe(tempo)
  })

  it('finds a place on the slider for any range, and none without limits', () => {
    expect(tempoOf({ min: 100, max: 140 })).toBe(120)
    expect(tempoOf({ min: 180 })).toBe(180)
    expect(tempoOf({ max: 10 })).toBe(40)
    expect(tempoOf({})).toBeNull()
  })

  it('names the tempo only when the range is the one the slider makes', () => {
    expect(tempoLabel({ min: 118, max: 138 })).toBe('128 BPM ±10')
    expect(tempoLabel({ min: 100, max: 140 })).toBe('100 to 140 BPM')
    expect(tempoLabel({ min: 180 })).toBe('180 BPM and up')
    expect(tempoLabel({})).toBe('Any BPM')
    expect(bpmLabel({ min: 118, max: 138 })).toBe('118 to 138 BPM')
  })
})
