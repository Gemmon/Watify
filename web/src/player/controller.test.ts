import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { client } from '../api/generated/client.gen'
import {
  attachAudio,
  next,
  playQueue,
  previous,
  refreshCover,
  removeFromQueue,
  scrub,
  seek,
  stopPlayback,
} from './controller'
import { queueEnd, queueStart } from './listens'
import { setPlaybackSpeed } from './speed'
import { currentTrack, shownMs, usePlayer } from './store'

vi.mock('./listens', () => ({
  queueStart: vi.fn(),
  queueEnd: vi.fn(),
  flushListens: vi.fn(() => Promise.resolve()),
  flushOnPageHide: vi.fn(),
}))

/** Just enough of an HTMLAudioElement: jsdom cannot play media. */
class FakeAudio extends EventTarget {
  src = ''
  currentTime = 0
  duration = 40
  paused = true
  seeking = false
  volume = 1
  muted = false
  preload = ''
  playbackRate = 1
  defaultPlaybackRate = 1
  preservesPitch = false
  play() {
    this.paused = false
    this.dispatchEvent(new Event('playing'))
    return Promise.resolve()
  }
  pause() {
    if (this.paused) return
    this.paused = true
    this.dispatchEvent(new Event('pause'))
  }
  load() {
    this.currentTime = 0
  }
  removeAttribute() {
    this.src = ''
  }
  tick(seconds: number) {
    this.currentTime = seconds
    this.dispatchEvent(new Event('timeupdate'))
  }
}

const tracks = [
  { id: 'a', title: 'Track A' },
  { id: 'b', title: 'Track B' },
]

describe('player controller', () => {
  let audio: FakeAudio
  let detach: () => void

  beforeEach(() => {
    vi.mocked(queueStart).mockClear()
    vi.mocked(queueEnd).mockClear()
    client.setConfig({
      baseUrl: 'http://localhost/api',
      fetch: (request) => {
        const url = request instanceof Request ? request.url : String(request)
        const id = new URL(url).pathname.split('/')[3] ?? ''
        const expires = new Date(Date.now() + 3_600_000).toISOString()
        return Promise.resolve(
          new Response(JSON.stringify({ url: `https://media.test/${id}`, expires_at: expires }), {
            status: 200,
            headers: { 'content-type': 'application/json' },
          }),
        )
      },
    })
    audio = new FakeAudio()
    detach = attachAudio(audio as unknown as HTMLAudioElement)
  })

  afterEach(async () => {
    await stopPlayback()
    detach()
  })

  it('gives queued copies of a track its changed cover, and leaves the rest alone', () => {
    playQueue(
      [
        { id: 'a', title: 'A', coverUrl: 'https://s/a?sig=1', coverVersion: 'v1' },
        { id: 'b', title: 'B', coverUrl: 'https://s/b', coverVersion: 'b1' },
      ],
      0,
      'playlist',
    )
    const before = usePlayer.getState().tracks
    refreshCover({ id: 'a', title: 'A', coverUrl: 'https://s/a?sig=2', coverVersion: 'v1' })
    expect(usePlayer.getState().tracks).toBe(before)
    refreshCover({ id: 'a', title: 'A', coverUrl: 'https://s/a?sig=3', coverVersion: 'v2' })
    expect(usePlayer.getState().tracks).toEqual([
      { id: 'a', title: 'A', coverUrl: 'https://s/a?sig=3', coverVersion: 'v2' },
      { id: 'b', title: 'B', coverUrl: 'https://s/b', coverVersion: 'b1' },
    ])
    refreshCover({ id: 'a', title: 'A', coverUrl: null, coverVersion: null })
    expect(currentTrack(usePlayer.getState())?.coverUrl).toBeNull()
  })

  it('takes a deleted track out of the queue and plays the next one in its place', async () => {
    playQueue(
      [
        { id: 'a', title: 'A' },
        { id: 'gone', title: 'Gone' },
        { id: 'b', title: 'B' },
        { id: 'gone', title: 'Gone' },
      ],
      1,
      'playlist',
    )
    removeFromQueue('b')
    expect(currentTrack(usePlayer.getState())?.id).toBe('gone')
    removeFromQueue('gone')
    const state = usePlayer.getState()
    expect(state.tracks.map((track) => track.id)).toEqual(['a'])
    expect(currentTrack(state)?.id).toBe('a')
    await vi.waitFor(() => {
      expect(audio.src).toBe('https://media.test/a')
    })
    removeFromQueue('a')
    expect(usePlayer.getState().tracks).toEqual([])
  })

  it('shows a drag without moving the audio, and the new place at once after the seek', async () => {
    playQueue(tracks, 0, 'playlist')
    await vi.waitFor(() => {
      expect(usePlayer.getState().playing).toBe(true)
    })
    audio.tick(3)
    scrub(20_000)
    expect(audio.currentTime).toBe(3)
    expect(shownMs(usePlayer.getState())).toBe(20_000)
    audio.tick(4) // playback goes on under the drag
    expect(shownMs(usePlayer.getState())).toBe(20_000)
    seek(20_000)
    expect(audio.currentTime).toBe(20)
    expect(usePlayer.getState()).toMatchObject({ currentMs: 20_000, scrubMs: null })

    scrub(30_000)
    next() // another track: the drag is over
    expect(usePlayer.getState().scrubMs).toBeNull()
  })

  it('plays the stream URL and sends start, then end with the time listened on skip', async () => {
    playQueue(tracks, 0, 'playlist')
    await vi.waitFor(() => {
      expect(queueStart).toHaveBeenCalledWith({ trackId: 'a', source: 'playlist', positionMs: 0 })
    })
    expect(audio.src).toBe('https://media.test/a')
    expect(usePlayer.getState().playing).toBe(true)

    audio.tick(1)
    audio.tick(2)
    audio.tick(30) // a jump (a seek), not listening
    next()
    expect(queueEnd).toHaveBeenCalledWith(
      expect.objectContaining({ trackId: 'a', reason: 'skip', listenedMs: 2000 }),
    )
    await vi.waitFor(() => {
      expect(queueStart).toHaveBeenLastCalledWith(expect.objectContaining({ trackId: 'b' }))
    })
    expect(currentTrack(usePlayer.getState())?.id).toBe('b')

    previous()
    expect(queueEnd).toHaveBeenLastCalledWith(
      expect.objectContaining({ trackId: 'b', reason: 'skip' }),
    )
    await vi.waitFor(() => {
      expect(queueStart).toHaveBeenLastCalledWith(expect.objectContaining({ trackId: 'a' }))
    })
  })

  it('plays at the chosen speed in pitch, and counts track time listened, not minutes spent', async () => {
    setPlaybackSpeed(1.5)
    expect(audio).toMatchObject({
      playbackRate: 1.5,
      defaultPlaybackRate: 1.5,
      preservesPitch: true,
    })
    playQueue(tracks, 0, 'playlist')
    await vi.waitFor(() => {
      expect(queueStart).toHaveBeenCalledWith(expect.objectContaining({ trackId: 'a' }))
    })
    audio.tick(1.5)
    audio.tick(3) // two seconds of a clock at 1.5×
    next()
    expect(queueEnd).toHaveBeenCalledWith(
      expect.objectContaining({ trackId: 'a', reason: 'skip', listenedMs: 3000 }),
    )
    setPlaybackSpeed(1)
    expect(audio.playbackRate).toBe(1)
  })

  it('ends with complete at the end of the queue and stops', async () => {
    playQueue(tracks, 1, 'track')
    await vi.waitFor(() => {
      expect(queueStart).toHaveBeenCalledWith(expect.objectContaining({ trackId: 'b' }))
    })
    audio.tick(0.5)
    audio.paused = true
    audio.dispatchEvent(new Event('ended'))
    expect(queueEnd).toHaveBeenCalledWith(
      expect.objectContaining({ trackId: 'b', reason: 'complete' }),
    )
    expect(usePlayer.getState().playing).toBe(false)
  })

  it('ends the listen with stop when playback is stopped', async () => {
    playQueue(tracks, 0, 'track')
    await vi.waitFor(() => {
      expect(queueStart).toHaveBeenCalled()
    })
    await stopPlayback()
    expect(queueEnd).toHaveBeenCalledWith(expect.objectContaining({ trackId: 'a', reason: 'stop' }))
    expect(currentTrack(usePlayer.getState())).toBeNull()
  })
})
