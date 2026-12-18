import { create } from 'zustand'
import { formatNumber } from '../lib/format'

/** The playback speed (D-085): one for every track, kept in this browser only. */
const KEY = 'watify.playback-speed'

export const MIN_SPEED = 0.5
export const MAX_SPEED = 2
export const SPEED_STEP = 0.01

/** Within the limits and on the 0.01 grid (SPEED_STEP); 1 for anything that is not a number. */
export function clampSpeed(speed: number): number {
  if (!Number.isFinite(speed)) return 1
  const clamped = Math.min(MAX_SPEED, Math.max(MIN_SPEED, speed))
  return Math.round(clamped * 100) / 100
}

function load(): number {
  try {
    const stored = localStorage.getItem(KEY)
    return stored === null ? 1 : clampSpeed(Number(stored))
  } catch {
    return 1
  }
}

export const usePlaybackSpeed = create<{ speed: number }>()(() => ({ speed: load() }))

export function setPlaybackSpeed(speed: number) {
  const next = clampSpeed(speed)
  try {
    if (next === 1) localStorage.removeItem(KEY)
    else localStorage.setItem(KEY, String(next))
  } catch {
    // No storage: the speed lasts until the page is reloaded.
  }
  usePlaybackSpeed.setState({ speed: next })
}

/** "1.10×": always two decimals, so the label does not jump while the slider moves. */
export function formatSpeed(speed: number): string {
  return `${formatNumber(speed, { minimumFractionDigits: 2, maximumFractionDigits: 2 })}×`
}

/** The tempo heard at `speed`: the track's own BPM times the speed. */
export function bpmAtSpeed(bpm: number, speed: number): number {
  return bpm * speed
}

/** The tempo heard: the track's BPM at the chosen speed, or null without a BPM. */
export function useBpmHeard(bpm: number | null | undefined): number | null {
  const speed = usePlaybackSpeed((state) => state.speed)
  return bpm == null ? null : bpmAtSpeed(bpm, speed)
}
