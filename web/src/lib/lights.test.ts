import { afterEach, describe, expect, it } from 'vitest'
import { parseLights, setLights, setWave, useLights } from './lights'

afterEach(() => {
  setLights('medium')
})

describe('lights', () => {
  it('reads anything unknown as the default', () => {
    expect(parseLights('off')).toBe('off')
    expect(parseLights(null)).toBe('medium')
    expect(parseLights('blinding')).toBe('medium')
  })

  it('waves only when asked to, and remembers it', () => {
    expect(useLights.getState().wave).toBe(false)
    setWave(true)
    expect(useLights.getState().wave).toBe(true)
    expect(localStorage.getItem('watify.wave')).toBe('on')
    setWave(false)
    expect(localStorage.getItem('watify.wave')).toBeNull()
  })

  it('remembers the choice', () => {
    setLights('off')
    expect(useLights.getState().lights).toBe('off')
    expect(localStorage.getItem('watify.lights')).toBe('off')
    setLights('medium')
    expect(localStorage.getItem('watify.lights')).toBeNull()
  })
})
