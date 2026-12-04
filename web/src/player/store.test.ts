import { describe, expect, it } from 'vitest'
import { formatTime } from './format'
import { barHeights, parsePeaks } from './peaks'
import {
  currentTrack,
  inOrder,
  nextPosition,
  nextRepeat,
  previousPosition,
  shuffledOrder,
} from './store'

describe('queue navigation', () => {
  const order = inOrder(3)

  it('moves forward and stops at the end without repeat', () => {
    expect(nextPosition({ order, position: 0, repeat: 'off' }, false)).toBe(1)
    expect(nextPosition({ order, position: 2, repeat: 'off' }, false)).toBeNull()
    expect(nextPosition({ order, position: 2, repeat: 'off' }, true)).toBeNull()
  })

  it('wraps on repeat all and stays on repeat one only when the track ended', () => {
    expect(nextPosition({ order, position: 2, repeat: 'all' }, false)).toBe(0)
    expect(nextPosition({ order, position: 1, repeat: 'one' }, true)).toBe(1)
    expect(nextPosition({ order, position: 1, repeat: 'one' }, false)).toBe(2)
  })

  it('goes back, and from the start only wraps on repeat all', () => {
    expect(previousPosition({ order, position: 2, repeat: 'off' })).toBe(1)
    expect(previousPosition({ order, position: 0, repeat: 'off' })).toBe(0)
    expect(previousPosition({ order, position: 0, repeat: 'all' })).toBe(2)
  })

  it('shuffles every index once, starting with the current one', () => {
    let seed = 0.37
    const random = () => (seed = (seed * 9301 + 0.49297) % 1)
    const shuffled = shuffledOrder(10, 4, random)
    expect(shuffled[0]).toBe(4)
    expect([...shuffled].sort((a, b) => a - b)).toEqual(inOrder(10))
    expect(shuffledOrder(0, 0)).toEqual([])
  })

  it('finds the current track through the order', () => {
    const tracks = [
      { id: 'a', title: 'A' },
      { id: 'b', title: 'B' },
    ]
    expect(currentTrack({ tracks, order: [1, 0], position: 0 })?.id).toBe('b')
    expect(currentTrack({ tracks, order: [], position: 0 })).toBeNull()
  })

  it('cycles repeat off, all, one', () => {
    expect(nextRepeat('off')).toBe('all')
    expect(nextRepeat('all')).toBe('one')
    expect(nextRepeat('one')).toBe('off')
  })
})

describe('waveform helpers', () => {
  it('accepts only a non-empty list of numbers as peaks', () => {
    expect(parsePeaks([0.1, 0.5])).toEqual([0.1, 0.5])
    expect(parsePeaks([])).toBeNull()
    expect(parsePeaks(['x'])).toBeNull()
    expect(parsePeaks({ peaks: [1] })).toBeNull()
  })

  it('takes the loudest peak per bar and draws a flat line without peaks', () => {
    expect(barHeights([0.1, 0.9, 0.2, 0.3], 2)).toEqual([0.9, 0.3])
    expect(barHeights(null, 3)).toEqual([0.08, 0.08, 0.08])
    expect(barHeights([0.5], 0)).toEqual([])
  })

  it('formats times', () => {
    expect(formatTime(0)).toBe('0:00')
    expect(formatTime(83_400)).toBe('1:23')
    expect(formatTime(3_723_000)).toBe('1:02:03')
  })
})
