import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  type KeyboardEvent,
  type PointerEvent,
} from 'react'
import { useCoverHue } from '../lib/cover-hue'
import { usePrefersReducedMotion } from '../lib/reduced-motion'
import { useTheme } from '../lib/theme'
import { cn } from '../lib/utils'
import { currentTimeMs, scrub, seek } from './controller'
import { formatTime } from './format'
import { coneStyle, usePeaks } from './light'
import { follow, loudnessOf } from './loudness'
import { barHeights } from './peaks'

const BAR_WIDTH = 2
const BAR_GAP = 1
const HEIGHT = 40
const KEY_STEP_MS = 5_000

/** The cone of light at the playhead, in px: it stands under the bars and opens above them. */
const GLOW = { width: 260, height: 130, below: 40 }

interface Props {
  trackId: string
  /** The uploaded cover, whose colour the glow takes; without one the generated cover's. */
  coverUrl: string | null | undefined
  durationMs: number
  currentMs: number
  playing: boolean
  /** Only the picture: this track is not in the player, so there is nothing to seek in. */
  disabled?: boolean
}

/**
 * The track's waveform on a canvas, drawn from its peaks. Click, drag or arrow keys
 * seek; a drag shows where it points and the audio jumps once, on release (#127).
 * The playhead moves smoothly (requestAnimationFrame) while playing, except under
 * prefers-reduced-motion, where it steps once a second.
 */
export function Waveform({
  trackId,
  coverUrl,
  durationMs,
  currentMs,
  playing,
  disabled = false,
}: Props) {
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const glowRef = useRef<HTMLDivElement>(null)
  const hue = useCoverHue(trackId, coverUrl)
  const reducedMotion = usePrefersReducedMotion()
  const dark = useTheme((state) => state.dark)
  const peaks = usePeaks(trackId)
  const loudness = useMemo(() => loudnessOf(peaks.data ?? null), [peaks.data])
  const light = useRef({ level: 0.5, at: 0 })
  const heights = useRef<number[]>([])
  const drag = useRef<{ pointerId: number; ms: number } | null>(null)

  const draw = useCallback(
    (positionMs: number) => {
      const canvas = canvasRef.current
      if (!canvas) return
      const context = canvas.getContext('2d')
      if (!context) return
      const ratio = window.devicePixelRatio || 1
      const width = canvas.clientWidth
      if (glowRef.current) {
        const part = durationMs > 0 ? positionMs / durationMs : 0
        const now = performance.now()
        const { level, at } = light.current
        // Breathes with the music while it plays; still while paused and under reduced motion.
        const next = playing && !reducedMotion ? follow(level, loudness(part), now - at) : 0.5
        light.current = { level: next, at: now }
        glowRef.current.style.transform = `translateX(${String(part * width - GLOW.width / 2)}px) scale(${String(0.8 + 0.4 * next)}, ${String(0.85 + 0.15 * next)})`
      }
      if (canvas.width !== Math.round(width * ratio)) {
        canvas.width = Math.round(width * ratio)
        canvas.height = Math.round(HEIGHT * ratio)
      }
      const bars = Math.floor(width / (BAR_WIDTH + BAR_GAP))
      if (heights.current.length !== bars) heights.current = barHeights(peaks.data ?? null, bars)
      const style = getComputedStyle(canvas)
      const played = style.getPropertyValue('--primary').trim() || '#9c5402'
      const rest = style.getPropertyValue('--muted-foreground').trim() || '#565176'
      const playedBars = durationMs > 0 ? (positionMs / durationMs) * bars : 0
      context.setTransform(ratio, 0, 0, ratio, 0, 0)
      context.clearRect(0, 0, width, HEIGHT)
      heights.current.forEach((value, bar) => {
        const height = Math.max(1, value * HEIGHT)
        context.fillStyle = bar < playedBars ? played : rest
        context.fillRect(bar * (BAR_WIDTH + BAR_GAP), (HEIGHT - height) / 2, BAR_WIDTH, height)
      })
    },
    [durationMs, peaks.data, loudness, playing, reducedMotion],
  )

  // New peaks: recompute the bars.
  useEffect(() => {
    heights.current = []
  }, [peaks.data])

  // Smooth playhead while playing, unless the user asked for less motion.
  useEffect(() => {
    if (!playing || reducedMotion) return
    let frame = requestAnimationFrame(function tick() {
      draw(currentTimeMs())
      frame = requestAnimationFrame(tick)
    })
    return () => {
      cancelAnimationFrame(frame)
    }
  }, [playing, reducedMotion, draw])

  // Otherwise redraw on store updates; in whole seconds under reduced motion.
  const stepped = reducedMotion ? Math.floor(currentMs / 1000) * 1000 : currentMs
  useEffect(() => {
    if (playing && !reducedMotion) return
    draw(stepped)
    // `dark`: the colours are read from CSS while drawing, so a theme change redraws.
  }, [stepped, playing, reducedMotion, draw, dark, disabled])

  // The drag belongs to one track: it ends when the track changes or the waveform goes away.
  useEffect(
    () => () => {
      if (!drag.current) return
      drag.current = null
      scrub(null)
    },
    [trackId, disabled],
  )

  const pointAt = (event: PointerEvent<HTMLDivElement>) => {
    const box = event.currentTarget.getBoundingClientRect()
    if (box.width <= 0 || durationMs <= 0) return null
    return Math.min(1, Math.max(0, (event.clientX - box.left) / box.width)) * durationMs
  }

  const onPointerDown = (event: PointerEvent<HTMLDivElement>) => {
    if (drag.current || event.button !== 0) return
    const ms = pointAt(event)
    if (ms === null) return
    // From here the pointer reports to this element, also when it leaves it.
    event.currentTarget.setPointerCapture(event.pointerId)
    drag.current = { pointerId: event.pointerId, ms }
    scrub(ms)
  }

  const onPointerMove = (event: PointerEvent<HTMLDivElement>) => {
    if (drag.current?.pointerId !== event.pointerId) return
    const ms = pointAt(event)
    if (ms === null) return
    drag.current.ms = ms
    scrub(ms)
  }

  const onPointerUp = (event: PointerEvent<HTMLDivElement>) => {
    if (drag.current?.pointerId !== event.pointerId) return
    const { ms } = drag.current
    drag.current = null
    seek(ms)
  }

  /** Escape, a swipe the browser took over to scroll, or a lost pointer: playback stays. */
  const cancelDrag = () => {
    if (!drag.current) return
    drag.current = null
    scrub(null)
  }

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (drag.current) {
      if (event.key !== 'Escape') return
      event.preventDefault()
      event.stopPropagation()
      cancelDrag()
      return
    }
    const moves: Record<string, number> = {
      ArrowLeft: currentMs - KEY_STEP_MS,
      ArrowDown: currentMs - KEY_STEP_MS,
      ArrowRight: currentMs + KEY_STEP_MS,
      ArrowUp: currentMs + KEY_STEP_MS,
      Home: 0,
      End: durationMs,
    }
    const target = moves[event.key]
    if (target === undefined) return
    event.preventDefault()
    event.stopPropagation()
    seek(target)
  }

  return (
    <div
      role="slider"
      tabIndex={disabled ? -1 : 0}
      aria-disabled={disabled || undefined}
      aria-label="Seek"
      aria-valuemin={0}
      aria-valuemax={Math.round(durationMs / 1000)}
      aria-valuenow={Math.round(currentMs / 1000)}
      aria-valuetext={`${formatTime(currentMs)} of ${formatTime(durationMs)}`}
      onPointerDown={disabled ? undefined : onPointerDown}
      onPointerMove={onPointerMove}
      onPointerUp={onPointerUp}
      onPointerCancel={cancelDrag}
      onLostPointerCapture={cancelDrag}
      onKeyDown={disabled ? undefined : onKeyDown}
      className={cn(
        'relative w-full rounded focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary',
        // pan-y: a vertical swipe still scrolls the page, a horizontal one drags.
        !disabled && 'cursor-pointer touch-pan-y select-none',
      )}
    >
      {/* A cone of light at the playhead in the cover's hue (D-065). Decoration only: it lies behind the
          text and the bars (the panel around isolates), at one lightness for every cover. */}
      {!disabled && (
        <div
          ref={glowRef}
          aria-hidden="true"
          data-testid="waveform-glow"
          className={cn(
            'pointer-events-none absolute left-0 -z-10 transition-opacity duration-700',
            // The strongest that leaves the bars 3:1 in every hue (NFR-032).
            hue === null ? 'opacity-0' : 'opacity-60 dark:opacity-35',
          )}
          style={{
            width: GLOW.width,
            height: GLOW.height,
            bottom: -GLOW.below,
            ...coneStyle(hue, 48),
          }}
        />
      )}
      <canvas ref={canvasRef} aria-hidden="true" className="block h-10 w-full" />
    </div>
  )
}
