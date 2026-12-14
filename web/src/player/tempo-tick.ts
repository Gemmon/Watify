import { create } from 'zustand'
import { usePlayer } from './store'

/** Whether the tempo slider ticks; kept in this browser only (D-067). */
const KEY = 'watify.bpm-tick'

/** How long it ticks after a change made without dragging, such as with the arrow keys. */
const LINGER_MS = 2000

const LOUDNESS = 0.24

function load(): boolean {
  try {
    return localStorage.getItem(KEY) !== 'off'
  } catch {
    return true
  }
}

export const useTempoTick = create<{ on: boolean }>()(() => ({ on: load() }))

export function setTempoTick(on: boolean) {
  try {
    if (on) localStorage.removeItem(KEY)
    else localStorage.setItem(KEY, 'off')
  } catch {
    // No storage: the choice lasts until the page is reloaded.
  }
  useTempoTick.setState({ on })
  if (!on) stopTicking()
}

let audio: AudioContext | null = null
let interval = 0
let lastTick = 0
let nextTick: ReturnType<typeof setTimeout> | undefined
let ending: ReturnType<typeof setTimeout> | undefined

/** One short knock, as on wood: the pitch falls fast while the sound dies away. */
function click() {
  // A paused context would keep the clicks and play them all at once later.
  if (audio?.state !== 'running') return
  const now = audio.currentTime
  const tone = audio.createOscillator()
  const gain = audio.createGain()
  tone.type = 'triangle'
  tone.frequency.setValueAtTime(450, now)
  tone.frequency.exponentialRampToValueAtTime(320, now + 0.025)
  gain.gain.setValueAtTime(LOUDNESS, now)
  gain.gain.exponentialRampToValueAtTime(0.0001, now + 0.07)
  tone.connect(gain).connect(audio.destination)
  tone.start(now)
  tone.stop(now + 0.08)
}

function tick() {
  // Two tempos at once help nobody: music that plays goes first.
  if (!usePlayer.getState().playing) click()
  lastTick = performance.now()
  nextTick = setTimeout(tick, interval)
}

/** Browsers start sound only after the user did something, so this is called from their events. */
function wakeAudio() {
  if (typeof AudioContext === 'undefined') return
  try {
    audio ??= new AudioContext()
    if (audio.state !== 'running') audio.resume().catch(() => undefined)
  } catch {
    // No sound on this device: the slider works without it.
  }
}

/**
 * Ticks at `bpm`, or changes the tempo of the ticking under way without losing the beat.
 * While `held` it goes on until `stopTicking`, otherwise it ends by itself.
 */
export function tickAt(bpm: number, held: boolean) {
  if (!useTempoTick.getState().on) return
  wakeAudio()
  clearTimeout(ending)
  ending = held ? undefined : setTimeout(stopTicking, LINGER_MS)
  interval = 60_000 / bpm
  if (nextTick === undefined) {
    tick()
    return
  }
  clearTimeout(nextTick)
  nextTick = setTimeout(tick, Math.max(0, lastTick + interval - performance.now()))
}

export function stopTicking() {
  clearTimeout(nextTick)
  clearTimeout(ending)
  nextTick = undefined
  ending = undefined
}
