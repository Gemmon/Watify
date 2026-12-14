import { create } from 'zustand'

/** How strong the light around the page is (D-065); kept in this browser only, like the theme. */
export const LIGHTS = ['off', 'low', 'medium', 'high'] as const
export type Lights = (typeof LIGHTS)[number]

const KEY = 'watify.lights'
const DEFAULT: Lights = 'medium'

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

/** Changed only by `setLights`. */
export const useLights = create<{ lights: Lights }>()(() => ({ lights: load() }))

export function setLights(lights: Lights) {
  try {
    if (lights === DEFAULT) localStorage.removeItem(KEY)
    else localStorage.setItem(KEY, lights)
  } catch {
    // No storage: the choice lasts until the page is reloaded.
  }
  useLights.setState({ lights })
}
