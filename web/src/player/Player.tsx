import { useTranslation } from 'react-i18next'
import { Link } from '@tanstack/react-router'
import { useEffect, useRef } from 'react'
import { Cover } from '../components/Cover'
import { LikeButton } from '../components/TrackActions'
import { Icon } from '../components/icons'
import { useLights } from '../lib/lights'
import { useSignedIn } from '../lib/session'
import { cn } from '../lib/utils'
import { formatNumber } from '../lib/format'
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
import { useBpmHeard } from './speed'
import { SpeedControl } from './SpeedControl'
import { currentTrack, nextPosition, shownMs, usePlayer } from './store'
import { Waveform } from './Waveform'

const REPEAT_LABEL = {
  off: 'player.repeatOff',
  all: 'player.repeatAll',
  one: 'player.repeatOne',
} as const

const CONTROL =
  'relative flex size-10 items-center justify-center rounded-full text-muted-foreground transition-colors hover:bg-muted hover:text-foreground disabled:pointer-events-none disabled:opacity-40'
/** A mode that is on: colour and a fill, so it does not rest on colour alone. */
const CONTROL_ON = 'bg-muted text-primary hover:text-primary'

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
  const { t } = useTranslation()
  const audioRef = useRef<HTMLAudioElement>(null)
  const state = usePlayer()
  const track = currentTrack(state)
  // StageLights draws the upper edge when it waves (a setting).
  const wave = useLights((choice) => choice.wave)
  const bpmHeard = useBpmHeard(track?.bpm)
  const signedIn = useSignedIn()

  useEffect(() => {
    const element = audioRef.current
    return element ? attachAudio(element) : undefined
  }, [])

  useShortcuts(track !== null)

  return (
    <section
      aria-label={t('player.player')}
      data-player-open={track ? '' : undefined}
      className={
        track
          ? cn(
              'border-t bg-surface px-4 py-3 sm:px-8 md:pr-[clamp(2rem,calc((100vw-71rem)/2),12.5rem)]',
              wave ? 'border-transparent' : 'border-border',
            )
          : undefined
      }
    >
      {/* Music only, no captions: the title and the controls carry everything. */}
      <audio ref={audioRef} data-testid="player-audio" />
      {track && (
        <div className="flex flex-col gap-2 md:grid md:grid-cols-[11rem_minmax(0,1fr)] md:items-center md:gap-x-6">
          {/* Beside the waveform and the controls, next to the cover at the foot of the side
              menu; on a phone above them, with the cover here. */}
          <div className="flex min-w-0 items-center gap-3 text-sm md:row-span-2">
            <Cover
              trackId={track.id}
              url={track.coverUrl}
              className="size-10 shrink-0 rounded-lg md:hidden"
            />
            <div className="flex min-w-0 flex-1 items-center gap-3 md:flex-col md:items-start md:gap-1">
              <p className="min-w-0 flex-1 truncate md:w-full">
                <span className="sr-only">{t('player.nowPlaying')} </span>
                <Link
                  to="/tracks/$trackId"
                  params={{ trackId: track.id }}
                  className="font-semibold underline-offset-4 hover:underline"
                  data-testid="now-playing"
                >
                  {track.title}
                </Link>
              </p>
              <p className="shrink-0 tabular-nums text-muted-foreground" aria-hidden="true">
                {formatTime(shownMs(state))} / {formatTime(state.durationMs)}
                {bpmHeard !== null && (
                  <span data-testid="player-bpm">
                    {' · '}
                    {t('tracks.bpm', {
                      value: formatNumber(bpmHeard, { maximumFractionDigits: 1 }),
                    })}
                  </span>
                )}
              </p>
            </div>
          </div>
          <Waveform
            trackId={track.id}
            durationMs={state.durationMs}
            currentMs={shownMs(state)}
            playing={state.playing && state.scrubMs === null}
          />
          <div className="flex flex-wrap items-center gap-1">
            <button
              type="button"
              aria-label={t('player.previousTrack')}
              aria-keyshortcuts="Shift+P"
              onClick={previous}
              className={CONTROL}
            >
              <Icon name="previous" />
            </button>
            <button
              type="button"
              aria-label={state.playing ? t('common.pause') : t('common.play')}
              aria-keyshortcuts="Space K"
              onClick={togglePlay}
              className="mx-1 flex size-11 items-center justify-center rounded-full bg-action text-action-foreground transition-colors hover:bg-action-hover"
            >
              <Icon name={state.playing ? 'pause' : 'play'} />
            </button>
            <button
              type="button"
              aria-label={t('player.nextTrack')}
              aria-keyshortcuts="Shift+N"
              disabled={nextPosition(state, false) === null}
              onClick={next}
              className={CONTROL}
            >
              <Icon name="next" />
            </button>
            <button
              type="button"
              aria-label={t('player.shuffle')}
              aria-pressed={state.shuffle}
              onClick={toggleShuffle}
              className={cn(CONTROL, state.shuffle && CONTROL_ON)}
            >
              <Icon name="shuffle" />
            </button>
            <button
              type="button"
              aria-label={t(REPEAT_LABEL[state.repeat])}
              onClick={cycleRepeat}
              className={cn(CONTROL, state.repeat !== 'off' && CONTROL_ON)}
            >
              <Icon name="repeat" />
              {state.repeat === 'one' && (
                <span aria-hidden="true" className="absolute top-0.5 right-1 text-xs font-bold">
                  1
                </span>
              )}
            </button>
            {signedIn && <LikeButton trackId={track.id} title={track.title} variant="ghost" />}
            <SpeedControl bpm={track.bpm} />
            <button
              type="button"
              aria-label={state.muted ? t('player.unmute') : t('player.mute')}
              aria-keyshortcuts="M"
              onClick={toggleMute}
              className={CONTROL}
            >
              <Icon name={state.muted ? 'muted' : 'volume'} />
            </button>
            <input
              type="range"
              aria-label={t('player.volume')}
              min={0}
              max={100}
              value={Math.round((state.muted ? 0 : state.volume) * 100)}
              onChange={(event) => {
                setVolume(Number(event.target.value) / 100)
              }}
              className="w-24 accent-primary max-sm:hidden"
            />
            <p role="status" className="ml-2 text-sm text-muted-foreground">
              {state.error ?? (state.loading ? t('common.loading') : '')}
            </p>
          </div>
        </div>
      )}
    </section>
  )
}
