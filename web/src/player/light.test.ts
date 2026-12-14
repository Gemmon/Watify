import { describe, expect, it } from 'vitest'
import { EDGE, edgeHeight, FRONT, lightHeight, type Scene } from './light'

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
      const loud = { ...scene, level: 1, time }
      expect(edgeHeight(700, loud) + lightHeight(700, loud)).toBeLessThan(FRONT)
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

describe('edgeHeight', () => {
  it('bulges under the playhead', () => {
    expect(edgeHeight(700, scene)).toBeGreaterThan(edgeHeight(700, { ...scene, playheadX: null }))
  })

  it('stays between the player and the top of its canvas', () => {
    for (const level of [0, 0.5, 1]) {
      for (let time = 0; time < 60; time += 0.5) {
        for (let x = 0; x <= 1600; x += 20) {
          const height = edgeHeight(x, { ...scene, level, time })
          expect(height).toBeGreaterThanOrEqual(0)
          expect(height).toBeLessThan(EDGE)
        }
      }
    }
  })
})
