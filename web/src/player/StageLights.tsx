import { useEffect, useMemo, useRef } from 'react'
import { useCoverHue } from '../lib/cover-hue'
import { usePrefersReducedMotion } from '../lib/reduced-motion'
import { cn } from '../lib/utils'
import { currentTimeMs } from './controller'
import { coneStyle, usePeaks } from './light'
import { follow, loudnessOf } from './loudness'
import { currentTrack, usePlayer } from './store'

/** Degrees the cones lean towards the page, and how far they swing around that. */
const LEAN = 9
const SWING = 5
const SWING_MS = 7_000

/**
 * Two cones of light at the sides of the page, in the hue of the cover (D-065). They grow with
 * the loudness of the music and swing slowly; they stand still while paused and under
 * prefers-reduced-motion. Decoration, behind everything: the layout isolates its column.
 */
export function StageLights() {
  const track = usePlayer(currentTrack)
  const playing = usePlayer((state) => state.playing)
  const durationMs = usePlayer((state) => state.durationMs)
  const reducedMotion = usePrefersReducedMotion()
  const hue = useCoverHue(track?.id ?? '', track?.coverUrl)
  const peaks = usePeaks(track?.id)
  const loudness = useMemo(() => loudnessOf(peaks.data ?? null), [peaks.data])
  const left = useRef<HTMLDivElement>(null)
  const right = useRef<HTMLDivElement>(null)
  const moving = playing && !reducedMotion
  const shown = track !== null && hue !== null

  useEffect(() => {
    function place(level: number, swing: number) {
      const height = 0.7 + 0.3 * level
      for (const [cone, side] of [
        [left.current, 1],
        [right.current, -1],
      ] as const) {
        if (!cone) continue
        cone.style.opacity = String(0.55 + 0.45 * level)
        cone.style.transform = `rotate(${String(side * (LEAN + swing))}deg) scaleY(${String(height)})`
      }
    }
    if (!moving) {
      place(0.3, 0)
      return
    }
    let level = 0.3
    let last = performance.now()
    const start = last
    let frame = requestAnimationFrame(function tick(now) {
      const part = durationMs > 0 ? currentTimeMs() / durationMs : 0
      level = follow(level, loudness(part), now - last)
      last = now
      place(level, SWING * Math.sin(((now - start) / SWING_MS) * 2 * Math.PI))
      frame = requestAnimationFrame(tick)
    })
    return () => {
      cancelAnimationFrame(frame)
    }
  }, [moving, loudness, durationMs, shown])

  if (!track) return null
  const cone = cn(
    'absolute bottom-0 h-[95dvh] w-[34rem] max-w-[120vw] will-change-transform',
    !moving && 'transition-[opacity,transform] duration-700',
  )
  return (
    <div
      aria-hidden="true"
      data-testid="stage-lights"
      className={cn(
        'pointer-events-none fixed inset-0 -z-10 overflow-hidden transition-opacity duration-700 md:left-60',
        // In the dark the cones are weaker until the page has free sides: text over them keeps
        // 4.5:1 in every hue.
        shown ? 'opacity-50 dark:opacity-20 dark:min-[90rem]:opacity-45' : 'opacity-0',
      )}
    >
      <div ref={left} className={cn(cone, 'left-0 -translate-x-1/2')} style={coneStyle(hue, 15)} />
      <div ref={right} className={cn(cone, 'right-0 translate-x-1/2')} style={coneStyle(hue, 15)} />
    </div>
  )
}
