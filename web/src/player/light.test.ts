import { describe, expect, it } from 'vitest'
import { FRONT, lightHeight, type Scene } from './light'

const scene: Scene = { width: 1600, height: 800, margin: 350, playheadX: 700, level: 0.5, time: 0 }

describe('lightHeight', () => {
  it('is high at both sides, low along the player and peaks at the playhead', () => {
    expect(lightHeight(0, scene)).toBeGreaterThan(300)
    expect(lightHeight(1600, scene)).toBeGreaterThan(300)
    expect(lightHeight(500, scene)).toBeLessThan(20)
    expect(lightHeight(700, scene)).toBeGreaterThan(lightHeight(500, scene) + 20)
  })

  it('keeps its tall sides beside the content', () => {
    const tight = { ...scene, width: 1200, margin: 152, playheadX: null }
    expect(lightHeight(20, tight)).toBeGreaterThan(300)
    expect(lightHeight(153, tight)).toBeLessThan(20)
  })

  it('has no sides where there is little room beside the content', () => {
    const narrow = { ...scene, width: 1040, margin: 72, playheadX: null }
    for (const x of [0, 12, 1028, 1040]) expect(lightHeight(x, narrow)).toBeLessThan(20)
  })

  it('stays within the strip that lies over the page, above the waves and the peak', () => {
    for (let time = 0; time < 60; time += 0.5) {
      expect(lightHeight(700, { ...scene, level: 1, time })).toBeLessThan(FRONT)
    }
  })

  it('has round tops at the sides, a little in from the edges', () => {
    expect(lightHeight(45, scene)).toBeGreaterThan(lightHeight(0, scene))
    expect(lightHeight(45, scene)).toBeGreaterThan(lightHeight(120, scene))
    expect(lightHeight(1565, scene)).toBeGreaterThan(lightHeight(1600, scene))
  })

  it('grows with the loudness', () => {
    const loud = { ...scene, level: 1 }
    expect(lightHeight(0, loud)).toBeGreaterThan(lightHeight(0, scene))
    expect(lightHeight(700, loud)).toBeGreaterThan(lightHeight(700, scene))
  })

  it('has no peak without a playhead', () => {
    expect(lightHeight(700, { ...scene, playheadX: null })).toBeLessThan(20)
  })
})
