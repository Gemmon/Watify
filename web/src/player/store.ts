import { create } from 'zustand'

/** A track in the play queue: enough to show it and to ask for its stream. */
export interface QueueTrack {
  id: string
  title: string
  coverUrl?: string | null
  /** Changes with the cover itself; the URL changes with every answer (#122). */
  coverVersion?: string | null
  /** The track's own tempo, for the tempo heard at another speed (D-085). */
  bpm?: number | null
}

export type Repeat = 'off' | 'all' | 'one'

export interface PlayerState {
  tracks: QueueTrack[]
  /** Play order: indexes into `tracks`, shuffled when `shuffle` is on. */
  order: number[]
  /** Where in `order` playback is. */
  position: number
  /** Listen-event source of the queue (search, playlist, track, ...). */
  source: string
  shuffle: boolean
  repeat: Repeat
  /** 0..1 */
  volume: number
  muted: boolean
  playing: boolean
  loading: boolean
  currentMs: number
  /** Where a drag on the waveform points; null when nobody drags. Playback goes on meanwhile. */
  scrubMs: number | null
  durationMs: number
  error: string | null
}

export const initialPlayerState: PlayerState = {
  tracks: [],
  order: [],
  position: 0,
  source: 'track',
  shuffle: false,
  repeat: 'off',
  volume: 1,
  muted: false,
  playing: false,
  loading: false,
  currentMs: 0,
  scrubMs: null,
  durationMs: 0,
  error: null,
}

/** The player's state (D-024). Changed only by `watify/player/controller`. */
export const usePlayer = create<PlayerState>()(() => ({ ...initialPlayerState }))

export function currentTrack(state: Pick<PlayerState, 'tracks' | 'order' | 'position'>) {
  const index = state.order[state.position]
  return index === undefined ? null : (state.tracks[index] ?? null)
}

/** The position to show: the drag while there is one, else playback. */
export function shownMs(state: Pick<PlayerState, 'currentMs' | 'scrubMs'>): number {
  return state.scrubMs ?? state.currentMs
}

/** 0..n-1 in order. */
export function inOrder(length: number): number[] {
  return Array.from({ length }, (_, index) => index)
}

/** A random order of 0..n-1 that starts with `first` (Fisher-Yates). */
export function shuffledOrder(length: number, first: number, random = Math.random): number[] {
  const rest = inOrder(length).filter((index) => index !== first)
  for (let i = rest.length - 1; i > 0; i--) {
    const j = Math.floor(random() * (i + 1))
    const swap = rest[i] as number
    rest[i] = rest[j] as number
    rest[j] = swap
  }
  return length > 0 ? [first, ...rest] : []
}

/**
 * The position after the current one, or null when the queue is over. `ended` means the
 * track played to its end: then repeat-one plays it again.
 */
export function nextPosition(
  state: Pick<PlayerState, 'order' | 'position' | 'repeat'>,
  ended: boolean,
): number | null {
  if (state.order.length === 0) return null
  if (ended && state.repeat === 'one') return state.position
  if (state.position + 1 < state.order.length) return state.position + 1
  return state.repeat === 'off' ? null : 0
}

/** The position before the current one; at the start, the start again (or the end on repeat). */
export function previousPosition(
  state: Pick<PlayerState, 'order' | 'position' | 'repeat'>,
): number {
  if (state.position > 0) return state.position - 1
  return state.repeat === 'all' ? Math.max(0, state.order.length - 1) : 0
}

export function nextRepeat(repeat: Repeat): Repeat {
  return repeat === 'off' ? 'all' : repeat === 'all' ? 'one' : 'off'
}
