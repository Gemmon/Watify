import { afterEach, describe, expect, it, vi } from 'vitest'
import { bpmAtSpeed, clampSpeed, formatSpeed, setPlaybackSpeed, usePlaybackSpeed } from './speed'

afterEach(() => {
  setPlaybackSpeed(1)
})

describe('playback speed', () => {
  it('stays between 0.5× and 2× on the 0.01 grid, and 1× for what is not a number', () => {
    expect(clampSpeed(0.1)).toBe(0.5)
    expect(clampSpeed(3)).toBe(2)
    expect(clampSpeed(0.57)).toBe(0.57)
    expect(clampSpeed(1.104)).toBe(1.1)
    expect(clampSpeed(Number.NaN)).toBe(1)
  })

  it('is kept in this browser, and 1× leaves nothing behind', () => {
    setPlaybackSpeed(1.1)
    expect(usePlaybackSpeed.getState().speed).toBe(1.1)
    expect(localStorage.getItem('watify.playback-speed')).toBe('1.1')
    setPlaybackSpeed(1)
    expect(localStorage.getItem('watify.playback-speed')).toBeNull()
  })

  it('reads the stored speed when the page loads, and ignores a broken one', async () => {
    localStorage.setItem('watify.playback-speed', '1.25')
    vi.resetModules()
    expect((await import('./speed')).usePlaybackSpeed.getState().speed).toBe(1.25)
    localStorage.setItem('watify.playback-speed', 'fast')
    vi.resetModules()
    expect((await import('./speed')).usePlaybackSpeed.getState().speed).toBe(1)
    localStorage.removeItem('watify.playback-speed')
  })

  it('names the speed with two decimals and the tempo heard', () => {
    expect(formatSpeed(1.1)).toBe('1.10×')
    expect(bpmAtSpeed(128, 1.1)).toBeCloseTo(140.8)
  })
})
