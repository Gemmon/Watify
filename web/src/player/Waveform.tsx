import { useTranslation } from 'react-i18next'
import { useCallback, useEffect, useRef, type KeyboardEvent, type PointerEvent } from 'react'
import { usePrefersReducedMotion } from '../lib/reduced-motion'
import { useTheme } from '../lib/theme'
import { cn } from '../lib/utils'
import { currentTimeMs, scrub, seek } from './controller'
import { formatTime } from './format'
import { barHeights } from './peaks'
import { usePeaks } from './use-peaks'

const BAR_WIDTH = 2
const BAR_GAP = 1
const HEIGHT = 40
const KEY_STEP_MS = 5_000

interface Props {
  trackId: string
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
export function Waveform({ trackId, durationMs, currentMs, playing, disabled = false }: Props) {
  const { t } = useTranslation()
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const reducedMotion = usePrefersReducedMotion()
  const dark = useTheme((state) => state.dark)
  const peaks = usePeaks(trackId)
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
    [durationMs, peaks.data],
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
  }, [stepped, playing, reducedMotion, draw, dark])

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
      aria-label={t('waveform.seek')}
      aria-valuemin={0}
      aria-valuemax={Math.round(durationMs / 1000)}
      aria-valuenow={Math.round(currentMs / 1000)}
      aria-valuetext={t('waveform.position', {
        value: formatTime(currentMs),
        value2: formatTime(durationMs),
      })}
      onPointerDown={disabled ? undefined : onPointerDown}
      onPointerMove={onPointerMove}
      onPointerUp={onPointerUp}
      onPointerCancel={cancelDrag}
      onLostPointerCapture={cancelDrag}
      onKeyDown={disabled ? undefined : onKeyDown}
      className={cn(
        'w-full rounded focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary',
        // pan-y: a vertical swipe still scrolls the page, a horizontal one drags.
        !disabled && 'cursor-pointer touch-pan-y select-none',
      )}
    >
      <canvas ref={canvasRef} aria-hidden="true" className="block h-10 w-full" />
    </div>
  )
}
