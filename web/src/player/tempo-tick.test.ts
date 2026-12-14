import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { usePlayer } from './store'
import { setTempoTick, stopTicking, tickAt, useTempoTick } from './tempo-tick'

const clicks = vi.fn()

class FakeAudioContext {
  state = 'running'
  currentTime = 0
  destination = {}
  createOscillator() {
    return {
      frequency: { setValueAtTime: vi.fn(), exponentialRampToValueAtTime: vi.fn() },
      connect: (node: unknown) => node,
      start: clicks,
      stop: vi.fn(),
    }
  }
  createGain() {
    return {
      gain: { setValueAtTime: vi.fn(), exponentialRampToValueAtTime: vi.fn() },
      connect: (node: unknown) => node,
    }
  }
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('AudioContext', FakeAudioContext)
  clicks.mockClear()
})

afterEach(() => {
  stopTicking()
  setTempoTick(true)
  usePlayer.setState({ playing: false })
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('tempo ticking', () => {
  it('ticks in the tempo while held, and stops when let go', () => {
    tickAt(120, true)
    vi.advanceTimersByTime(5000)
    expect(clicks).toHaveBeenCalledTimes(11)
    stopTicking()
    vi.advanceTimersByTime(5000)
    expect(clicks).toHaveBeenCalledTimes(11)
  })

  it('does not click for every step of a drag, only on the beat', () => {
    for (let bpm = 100; bpm <= 120; bpm += 1) {
      tickAt(bpm, true)
      vi.advanceTimersByTime(10)
    }
    expect(clicks).toHaveBeenCalledTimes(1)
    vi.advanceTimersByTime(300)
    expect(clicks).toHaveBeenCalledTimes(2)
  })

  it('ends by itself after a change with the keyboard', () => {
    tickAt(60, false)
    vi.advanceTimersByTime(10_000)
    expect(clicks.mock.calls.length).toBeLessThanOrEqual(3)
  })

  it('keeps quiet while music plays', () => {
    usePlayer.setState({ playing: true })
    tickAt(120, true)
    vi.advanceTimersByTime(2000)
    expect(clicks).not.toHaveBeenCalled()
  })

  it('can be turned off, and remembers it', () => {
    tickAt(120, true)
    setTempoTick(false)
    tickAt(130, true)
    vi.advanceTimersByTime(2000)
    expect(clicks).toHaveBeenCalledTimes(1)
    expect(localStorage.getItem('watify.bpm-tick')).toBe('off')
    setTempoTick(true)
    expect(localStorage.getItem('watify.bpm-tick')).toBeNull()
    expect(useTempoTick.getState().on).toBe(true)
  })
})
