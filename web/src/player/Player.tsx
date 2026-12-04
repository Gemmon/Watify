import { Link } from '@tanstack/react-router'
import { useEffect, useRef } from 'react'
import { Button } from '../components/ui/button'
import {
  attachAudio,
  cycleRepeat,
  next,
  previous,
  seekBy,
  setVolume,
  toggleMute,
  togglePlay,
  toggleShuffle,
} from './controller'
import { formatTime } from './format'
import { currentTrack, nextPosition, usePlayer } from './store'
import { Waveform } from './Waveform'

const REPEAT_LABEL = { off: 'Repeat: off', all: 'Repeat: all', one: 'Repeat: one' } as const

/** Keys that belong to the focused element and must not trigger a shortcut. */
function ownsKey(target: EventTarget | null, key: string): boolean {
  if (!(target instanceof HTMLElement)) return false
  if (target.isContentEditable || target.closest('input, textarea, select')) return true
  return key === ' ' && target.closest('button, a, [role="slider"]') !== null
}

/** Keyboard shortcuts (plan.md § 11): Space or K, J and L, Shift+N, Shift+P, M. */
function useShortcuts(active: boolean) {
  useEffect(() => {
    if (!active) return
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.defaultPrevented || event.ctrlKey || event.metaKey || event.altKey) return
      if (ownsKey(event.target, event.key)) return
      const actions: Record<string, (() => void) | undefined> = {
        ' ': togglePlay,
        k: togglePlay,
        j: () => {
          seekBy(-10)
        },
        l: () => {
          seekBy(10)
        },
        m: toggleMute,
        N: next,
        P: previous,
      }
      const key = event.shiftKey ? event.key.toUpperCase() : event.key.toLowerCase()
      const action = event.shiftKey && key !== 'N' && key !== 'P' ? undefined : actions[key]
      if (!action) return
      event.preventDefault()
      action()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => {
      window.removeEventListener('keydown', onKeyDown)
    }
  }, [active])
}

/**
 * The persistent player (plan.md § 11, D-024): it lives in the root layout, so playback
 * goes on while the routes change. The one <audio> element is always mounted.
 */
export function Player() {
  const audioRef = useRef<HTMLAudioElement>(null)
  const state = usePlayer()
  const track = currentTrack(state)

  useEffect(() => {
    const element = audioRef.current
    return element ? attachAudio(element) : undefined
  }, [])

  useShortcuts(track !== null)

  return (
    <section aria-label="Player" className="px-6 py-3">
      {/* Music only, no captions: the title and the controls carry everything. */}
      <audio ref={audioRef} data-testid="player-audio" />
      {track && (
        <div className="mx-auto flex max-w-3xl flex-col gap-2">
          <div className="flex items-center justify-between gap-4 text-sm">
            <p className="min-w-0 truncate">
              <span className="sr-only">Now playing: </span>
              <Link
                to="/tracks/$trackId"
                params={{ trackId: track.id }}
                className="font-medium underline-offset-4 hover:underline"
                data-testid="now-playing"
              >
                {track.title}
              </Link>
            </p>
            <p className="shrink-0 tabular-nums text-muted-foreground" aria-hidden="true">
              {formatTime(state.currentMs)} / {formatTime(state.durationMs)}
            </p>
          </div>
          <Waveform
            trackId={track.id}
            durationMs={state.durationMs}
            currentMs={state.currentMs}
            playing={state.playing}
          />
          <div className="flex flex-wrap items-center gap-2">
            <Button
              variant="outline"
              aria-label="Previous track"
              aria-keyshortcuts="Shift+P"
              onClick={previous}
            >
              <span aria-hidden="true">⏮</span>
            </Button>
            <Button
              aria-label={state.playing ? 'Pause' : 'Play'}
              aria-keyshortcuts="Space K"
              onClick={togglePlay}
            >
              <span aria-hidden="true">{state.playing ? '⏸' : '▶'}</span>
            </Button>
            <Button
              variant="outline"
              aria-label="Next track"
              aria-keyshortcuts="Shift+N"
              disabled={nextPosition(state, false) === null}
              onClick={next}
            >
              <span aria-hidden="true">⏭</span>
            </Button>
            <Button
              variant="outline"
              aria-label="Shuffle"
              aria-pressed={state.shuffle}
              onClick={toggleShuffle}
            >
              <span aria-hidden="true">⇄</span>
            </Button>
            <Button variant="outline" aria-label={REPEAT_LABEL[state.repeat]} onClick={cycleRepeat}>
              <span aria-hidden="true">{state.repeat === 'one' ? '↻1' : '↻'}</span>
            </Button>
            <Button variant="outline" aria-keyshortcuts="M" onClick={toggleMute}>
              {state.muted ? 'Unmute' : 'Mute'}
            </Button>
            <input
              type="range"
              aria-label="Volume"
              min={0}
              max={100}
              value={Math.round((state.muted ? 0 : state.volume) * 100)}
              onChange={(event) => {
                setVolume(Number(event.target.value) / 100)
              }}
              className="w-28 accent-primary"
            />
            <p role="status" className="text-sm text-muted-foreground">
              {state.error ?? (state.loading ? 'Loading…' : '')}
            </p>
          </div>
        </div>
      )}
    </section>
  )
}
