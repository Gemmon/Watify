import { translate } from '../i18n'
import { getTrackStream, type EndReason } from '../api/generated'
import { flushListens, flushOnPageHide, queueEnd, queueStart } from './listens'
import {
  currentTrack,
  initialPlayerState,
  inOrder,
  nextPosition,
  nextRepeat,
  previousPosition,
  shuffledOrder,
  usePlayer,
  type QueueTrack,
} from './store'
import { usePlaybackSpeed } from './speed'

/**
 * The player (plan.md § 11, D-018, D-024): the one HTMLAudioElement in the root layout,
 * driven from here. The store holds what the UI shows; this module holds the element.
 *
 * - The source is the presigned URL of `GET /tracks/{id}/stream`, asked for again a
 *   minute before `expires_at`, and on a media error mid-track (resuming where it was).
 * - Listen events: `start` on the first `playing` of a listen; `end` with the
 *   milliseconds actually played and why it ended: `complete`, `skip`, `stop`, or
 *   `close` on `pagehide` (D-021, D-046).
 */

const REFRESH_BEFORE_MS = 60_000
const MIN_REFRESH_WAIT_MS = 5_000
/** Fresh stream URLs asked for after media errors, per loaded track, before giving up. */
const MAX_RECOVERIES = 2
/** A timeupdate step longer than this is a jump, not listening. */
const MAX_STEP_S = 5

interface Listen {
  trackId: string
  source: string
  listenedMs: number
  lastTime: number
}

let audio: HTMLAudioElement | null = null
let loadedTrackId: string | null = null
let loadSeq = 0
let refreshTimer: ReturnType<typeof setTimeout> | undefined
let resumeAt: number | null = null
let recoveries = 0
let wantPlay = false
let listen: Listen | null = null

const set = usePlayer.setState
const get = usePlayer.getState

// --- listens -----------------------------------------------------------------------------

function account() {
  if (!audio || !listen) return
  const now = audio.currentTime
  const step = now - listen.lastTime
  if (step > 0 && step < MAX_STEP_S) listen.listenedMs += step * 1000
  listen.lastTime = now
}

function openListen() {
  if (!audio || !loadedTrackId) return
  const { source } = get()
  listen = { trackId: loadedTrackId, source, listenedMs: 0, lastTime: audio.currentTime }
  queueStart({ trackId: loadedTrackId, source, positionMs: audio.currentTime * 1000 })
}

function closeListen(reason: EndReason) {
  if (!audio || !listen) return
  if (!audio.paused && !audio.seeking) account()
  queueEnd({
    trackId: listen.trackId,
    source: listen.source,
    positionMs: audio.currentTime * 1000,
    listenedMs: listen.listenedMs,
    reason,
  })
  listen = null
}

// --- loading -----------------------------------------------------------------------------

function scheduleRefresh(expiresAt: string, seq: number, trackId: string) {
  clearTimeout(refreshTimer)
  const wait = Math.max(MIN_REFRESH_WAIT_MS, Date.parse(expiresAt) - Date.now() - REFRESH_BEFORE_MS)
  refreshTimer = setTimeout(() => {
    void refreshSource(seq, trackId)
  }, wait)
}

/** Ask for the stream URL and make it the source, starting at `startAt` seconds. */
async function setSource(seq: number, trackId: string, startAt: number): Promise<boolean> {
  try {
    const { data } = await getTrackStream({ path: { track_id: trackId }, throwOnError: true })
    if (seq !== loadSeq || !audio) return false
    resumeAt = startAt > 0 ? startAt : null
    audio.src = data.url
    loadedTrackId = trackId
    scheduleRefresh(data.expires_at, seq, trackId)
    return true
  } catch (error) {
    if (seq !== loadSeq) return false
    // Deleted (or hidden) since it was queued (#122): drop it and go on with the rest.
    if (isNotFound(error)) {
      removeFromQueue(trackId)
      return false
    }
    wantPlay = false
    set({
      loading: false,
      playing: false,
      error: translate('controller.thisTrackCannotBePlayedRightNow'),
    })
    return false
  }
}

async function refreshSource(seq: number, trackId: string) {
  if (!audio || seq !== loadSeq) return
  const resume = wantPlay
  if (await setSource(seq, trackId, audio.currentTime)) {
    if (resume) void play()
  }
}

async function load(autoplay: boolean) {
  const track = currentTrack(get())
  if (!audio || !track) return
  const seq = ++loadSeq
  wantPlay = autoplay
  audio.pause()
  clearTimeout(refreshTimer)
  loadedTrackId = null
  recoveries = 0
  set({ loading: true, error: null, currentMs: 0, scrubMs: null, durationMs: 0 })
  updateMetadata(track)
  if ((await setSource(seq, track.id, 0)) && autoplay) void play()
}

function recover() {
  if (!audio || !loadedTrackId) return
  if (recoveries >= MAX_RECOVERIES) {
    wantPlay = false
    set({
      loading: false,
      playing: false,
      error: translate('controller.playbackStoppedTheTrackCouldNotLoad'),
    })
    return
  }
  recoveries += 1
  const resume = wantPlay
  void setSource(loadSeq, loadedTrackId, get().currentMs / 1000).then((ok) => {
    if (ok && resume) void play()
  })
}

// --- element events ----------------------------------------------------------------------

const handlers: Partial<Record<keyof HTMLMediaElementEventMap, () => void>> = {
  playing: () => {
    recoveries = 0
    set({ playing: true, loading: false, error: null })
    if (!listen) openListen()
    updatePositionState()
  },
  pause: () => {
    account()
    set({ playing: false })
    updatePositionState()
  },
  waiting: () => {
    set({ loading: true })
  },
  canplay: () => {
    set({ loading: false })
  },
  loadedmetadata: () => {
    if (!audio) return
    if (resumeAt !== null) {
      audio.currentTime = resumeAt
      resumeAt = null
    }
    set({ durationMs: Number.isFinite(audio.duration) ? audio.duration * 1000 : 0 })
    updatePositionState()
  },
  durationchange: () => {
    if (audio && Number.isFinite(audio.duration)) set({ durationMs: audio.duration * 1000 })
  },
  timeupdate: () => {
    if (!audio) return
    if (!audio.paused && !audio.seeking) account()
    else if (listen) listen.lastTime = audio.currentTime
    set({ currentMs: audio.currentTime * 1000 })
  },
  seeked: () => {
    if (audio && listen) listen.lastTime = audio.currentTime
    updatePositionState()
  },
  ended: () => {
    closeListen('complete')
    advance(true)
  },
  volumechange: () => {
    if (audio) set({ volume: audio.volume, muted: audio.muted })
  },
  error: recover,
}

function onPageHide() {
  closeListen('close')
  flushOnPageHide()
}

/**
 * The speed (D-085), kept in pitch. `defaultPlaybackRate` too: loading a new source sets
 * `playbackRate` back to it. The time listened stays in track time (`currentTime`), so a
 * listen at 2× counts the music heard, not the minutes spent.
 */
function applySpeed(element: HTMLAudioElement, speed: number) {
  element.preservesPitch = true
  element.defaultPlaybackRate = speed
  element.playbackRate = speed
}

/** Give the player its element; returns the function that takes it back. */
export function attachAudio(element: HTMLAudioElement): () => void {
  audio = element
  element.preload = 'auto'
  const { volume, muted } = get()
  element.volume = volume
  element.muted = muted
  applySpeed(element, usePlaybackSpeed.getState().speed)
  const stopSpeed = usePlaybackSpeed.subscribe(({ speed }) => {
    applySpeed(element, speed)
    updatePositionState()
  })
  for (const [name, handler] of Object.entries(handlers)) element.addEventListener(name, handler)
  window.addEventListener('pagehide', onPageHide)
  setupMediaSession()
  return () => {
    stopSpeed()
    for (const [name, handler] of Object.entries(handlers)) {
      element.removeEventListener(name, handler)
    }
    window.removeEventListener('pagehide', onPageHide)
    if (audio === element) audio = null
  }
}

// --- actions -----------------------------------------------------------------------------

function advance(ended: boolean) {
  const state = get()
  const position = nextPosition(state, ended)
  if (position === null) {
    wantPlay = false
    set({ playing: false })
    return
  }
  if (position === state.position && audio) {
    audio.currentTime = 0
    void play()
    return
  }
  set({ position })
  void load(true)
}

/** Replace the queue and play `tracks[startIndex]`. */
export function playQueue(tracks: QueueTrack[], startIndex: number, source: string) {
  if (tracks.length === 0) return
  closeListen('skip')
  const { shuffle } = get()
  const start = Math.min(Math.max(0, startIndex), tracks.length - 1)
  set({
    tracks,
    order: shuffle ? shuffledOrder(tracks.length, start) : inOrder(tracks.length),
    position: shuffle ? 0 : start,
    source,
  })
  void load(true)
}

export async function play() {
  if (!audio) return
  wantPlay = true
  if (!loadedTrackId) {
    if (currentTrack(get()) && !get().loading) await load(true)
    return
  }
  try {
    await audio.play()
  } catch (error) {
    // AbortError: a new source replaced this one. NotSupportedError: `error` handles it.
    if (error instanceof DOMException && error.name === 'NotAllowedError') {
      wantPlay = false
      set({
        playing: false,
        loading: false,
        error: translate('controller.pressPlayToStartListening'),
      })
    }
  }
}

/**
 * A newer answer for a track that may be in the queue: when its cover changed (#122), every copy
 * of it in the queue takes the new cover, and so does the system's media notification.
 */
export function refreshCover(track: QueueTrack) {
  const state = usePlayer.getState()
  const stale = state.tracks.some(
    (queued) =>
      queued.id === track.id && (queued.coverVersion ?? null) !== (track.coverVersion ?? null),
  )
  if (!stale) return
  set({
    tracks: state.tracks.map((queued) =>
      queued.id === track.id
        ? { ...queued, coverUrl: track.coverUrl ?? null, coverVersion: track.coverVersion ?? null }
        : queued,
    ),
  })
  const current = currentTrack(usePlayer.getState())
  if (current?.id === track.id) updateMetadata(current)
}

/**
 * Takes a track out of the queue, every copy of it: after its owner deleted it, or when the
 * API no longer finds it (#122). When it was playing, the next track starts in its place.
 */
export function removeFromQueue(trackId: string) {
  const state = get()
  if (!state.tracks.some((track) => track.id === trackId)) return
  const current = currentTrack(state)
  const kept: number[] = []
  const newIndex = new Map<number, number>()
  state.tracks.forEach((track, index) => {
    if (track.id === trackId) return
    newIndex.set(index, kept.length)
    kept.push(index)
  })
  if (kept.length === 0) {
    void stopPlayback()
    return
  }
  const order: number[] = []
  let position = 0
  state.order.forEach((index, at) => {
    const moved = newIndex.get(index)
    if (at === state.position) position = order.length
    if (moved !== undefined) order.push(moved)
  })
  const tracks = kept.map((index) => state.tracks[index] as QueueTrack)
  if (current?.id !== trackId) {
    set({ tracks, order, position })
    return
  }
  // The playing track went: the one after it takes its place, wrapping round at the end.
  closeListen('skip')
  const resume = wantPlay
  set({ tracks, order, position: position % order.length })
  void load(resume)
}

function isNotFound(error: unknown): boolean {
  return typeof error === 'object' && error !== null && 'status' in error && error.status === 404
}

export function pause() {
  wantPlay = false
  audio?.pause()
}

export function togglePlay() {
  if (!audio) return
  if (audio.paused) void play()
  else pause()
}

export function hasNext(): boolean {
  return nextPosition(get(), false) !== null
}

export function next() {
  const state = get()
  const position = nextPosition(state, false)
  if (position === null) return
  closeListen('skip')
  set({ position })
  void load(true)
}

export function previous() {
  const state = get()
  if (!currentTrack(state)) return
  closeListen('skip')
  const position = previousPosition(state)
  if (position === state.position && audio) {
    audio.currentTime = 0
    if (audio.paused) void play()
    else openListen()
    return
  }
  set({ position })
  void load(true)
}

/** Show a position without playing from it, while the waveform is dragged; null ends it. */
export function scrub(ms: number | null) {
  set({ scrubMs: ms })
}

export function seek(ms: number) {
  scrub(null)
  if (!audio || !Number.isFinite(audio.duration)) return
  audio.currentTime = Math.min(Math.max(0, ms / 1000), audio.duration)
  // At once, not on the next timeupdate: the shown time must not flash back to the old place.
  set({ currentMs: audio.currentTime * 1000 })
}

export function seekBy(seconds: number) {
  if (audio) seek((audio.currentTime + seconds) * 1000)
}

export function setVolume(volume: number) {
  const clamped = Math.min(Math.max(0, volume), 1)
  set({ volume: clamped, muted: clamped === 0 ? get().muted : false })
  if (audio) {
    audio.volume = clamped
    if (clamped > 0) audio.muted = false
  }
}

export function toggleMute() {
  const muted = !get().muted
  set({ muted })
  if (audio) audio.muted = muted
}

export function toggleShuffle() {
  const state = get()
  const index = state.order[state.position]
  if (index === undefined) {
    set({ shuffle: !state.shuffle })
    return
  }
  set(
    state.shuffle
      ? { shuffle: false, order: inOrder(state.tracks.length), position: index }
      : { shuffle: true, order: shuffledOrder(state.tracks.length, index), position: 0 },
  )
}

export function cycleRepeat() {
  set({ repeat: nextRepeat(get().repeat) })
}

/** Stop and empty the player, and send the last listen events (before signing out). */
export async function stopPlayback(): Promise<void> {
  closeListen('stop')
  wantPlay = false
  loadSeq += 1
  loadedTrackId = null
  clearTimeout(refreshTimer)
  if (audio) {
    audio.pause()
    audio.removeAttribute('src')
    audio.load()
  }
  const { volume, muted } = get()
  set({ ...initialPlayerState, volume, muted })
  await flushListens()
}

/** Where playback is, read straight from the element (for smooth drawing). */
export function currentTimeMs(): number {
  return audio ? audio.currentTime * 1000 : 0
}

// --- Media Session -----------------------------------------------------------------------

function setupMediaSession() {
  if (!('mediaSession' in navigator)) return
  const session = navigator.mediaSession
  const actions: [MediaSessionAction, MediaSessionActionHandler][] = [
    ['play', () => void play()],
    ['pause', pause],
    ['previoustrack', previous],
    ['nexttrack', next],
    [
      'seekbackward',
      (details) => {
        seekBy(-(details.seekOffset ?? 10))
      },
    ],
    [
      'seekforward',
      (details) => {
        seekBy(details.seekOffset ?? 10)
      },
    ],
    [
      'seekto',
      (details) => {
        if (details.seekTime !== undefined) seek(details.seekTime * 1000)
      },
    ],
  ]
  for (const [action, handler] of actions) {
    try {
      session.setActionHandler(action, handler)
    } catch {
      // The browser does not know this action.
    }
  }
}

function updateMetadata(track: QueueTrack) {
  if (!('mediaSession' in navigator) || typeof MediaMetadata === 'undefined') return
  navigator.mediaSession.metadata = new MediaMetadata({
    title: track.title,
    artist: 'Watify',
    artwork: track.coverUrl ? [{ src: track.coverUrl, sizes: '512x512', type: 'image/webp' }] : [],
  })
}

function updatePositionState() {
  if (!('mediaSession' in navigator) || !audio) return
  navigator.mediaSession.playbackState = audio.paused ? 'paused' : 'playing'
  if (!Number.isFinite(audio.duration) || audio.duration <= 0) return
  try {
    navigator.mediaSession.setPositionState({
      duration: audio.duration,
      playbackRate: audio.playbackRate,
      position: Math.min(audio.currentTime, audio.duration),
    })
  } catch {
    // Not supported here.
  }
}
