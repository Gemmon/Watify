import { create } from 'zustand'

/** How strong the light around the page is (D-065); kept in this browser only, like the theme. */
export const LIGHTS = ['off', 'low', 'medium', 'high'] as const
export type Lights = (typeof LIGHTS)[number]

const KEY = 'watify.lights'
const DEFAULT: Lights = 'medium'
const WAVE_KEY = 'watify.wave'

/** A stored value as a choice; nothing or something unknown means the default. */
export function parseLights(raw: string | null): Lights {
  return LIGHTS.find((option) => option === raw) ?? DEFAULT
}

function load(): Lights {
  try {
    return parseLights(localStorage.getItem(KEY))
  } catch {
    return DEFAULT
  }
}

function loadWave(): boolean {
  try {
    return localStorage.getItem(WAVE_KEY) === 'on'
  } catch {
    return false
  }
}

/**
 * The light, and whether the player's upper edge waves with the music (off by default).
 * Changed only by `setLights` and `setWave`.
 */
export const useLights = create<{ lights: Lights; wave: boolean }>()(() => ({
  lights: load(),
  wave: loadWave(),
}))

export function setLights(lights: Lights) {
  try {
    if (lights === DEFAULT) localStorage.removeItem(KEY)
    else localStorage.setItem(KEY, lights)
  } catch {
    // No storage: the choice lasts until the page is reloaded.
  }
  useLights.setState({ lights })
}

export function setWave(wave: boolean) {
  try {
    if (wave) localStorage.setItem(WAVE_KEY, 'on')
    else localStorage.removeItem(WAVE_KEY)
  } catch {
    // No storage: the choice lasts until the page is reloaded.
  }
  useLights.setState({ wave })
}
