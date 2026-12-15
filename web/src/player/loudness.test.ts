import { describe, expect, it } from 'vitest'
import { follow, loudnessOf } from './loudness'

describe('loudnessOf', () => {
  it('measures a place against the quiet and loud parts of the same track', () => {
    // A loudly mastered track: its peaks only move between 0.8 and 1.
    const loudness = loudnessOf([0.8, 0.8, 0.9, 1, 1])
    expect(loudness(0)).toBe(0)
    expect(loudness(0.5)).toBeCloseTo(0.5)
    expect(loudness(1)).toBe(1)
    expect(loudness(7)).toBe(1)
  })

  it('stays in the middle without peaks or for a flat track', () => {
    expect(loudnessOf(null)(0.3)).toBe(0.5)
    expect(loudnessOf([0.4, 0.4, 0.4])(0.3)).toBe(0.5)
  })
})

describe('follow', () => {
  it('moves towards the target without jumping to it', () => {
    const next = follow(0, 1, 16)
    expect(next).toBeGreaterThan(0)
    expect(next).toBeLessThan(0.2)
    expect(follow(0, 1, 5_000)).toBeCloseTo(1)
  })
})
