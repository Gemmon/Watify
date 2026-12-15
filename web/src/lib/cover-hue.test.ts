import { describe, expect, it } from 'vitest'
import { dominantHue } from './cover-hue'

type Colour = [number, number, number]
const picture = (...parts: [Colour, number][]) =>
  parts.flatMap(([colour, pixels]) => Array.from({ length: pixels }, () => [...colour, 255]).flat())

const RED: Colour = [220, 30, 30]
const BLUE: Colour = [30, 60, 220]
const GREY: Colour = [120, 120, 122]

describe('dominantHue', () => {
  it('finds the hue most of the colour has', () => {
    expect(dominantHue(picture([RED, 70], [BLUE, 30]))).toBeCloseTo(28, -1)
    expect(dominantHue(picture([RED, 30], [BLUE, 70]))).toBeCloseTo(266, -1)
  })

  it('lets a vivid motif beat a large grey background', () => {
    expect(dominantHue(picture([GREY, 85], [BLUE, 15]))).toBeCloseTo(266, -1)
  })

  it('has no hue for a grey picture, or one with only specks of colour', () => {
    expect(dominantHue(picture([GREY, 100]))).toBeNull()
    expect(dominantHue(picture([GREY, 99], [RED, 1]))).toBeNull()
  })
})
