import { useCallback, useEffect, useMemo, useRef } from 'react'
import { ACCENT_HUE, useCoverHue } from '../lib/cover-hue'
import { usePrefersReducedMotion } from '../lib/reduced-motion'
import { cn } from '../lib/utils'
import { currentTimeMs } from './controller'
import { FRONT, lightHeight } from './light'
import { follow, loudnessOf } from './loudness'
import { usePeaks } from './use-peaks'
import { currentTrack, shownMs, usePlayer } from './store'

/** Between two points of the line, in px. */
const STEP = 4

/**
 * One line of light around the page in the hue of the cover (D-065): high at the sides, low
 * along the player, with a peak over the playhead. It moves with the loudness of the music and
 * stands still while paused and under prefers-reduced-motion. Decoration only. Two canvases
 * show one shape: the cards would hide the peak, and the tall sides would lie over the text.
 */
export function StageLights() {
  const track = usePlayer(currentTrack)
  const playing = usePlayer((state) => state.playing)
  const durationMs = usePlayer((state) => state.durationMs)
  const positionMs = usePlayer(shownMs)
  const reducedMotion = usePrefersReducedMotion()
  const hue = useCoverHue(track?.id ?? '', track?.coverUrl)
  const peaks = usePeaks(track?.id)
  const loudness = useMemo(() => loudnessOf(peaks.data ?? null), [peaks.data])
  const back = useRef<HTMLCanvasElement>(null)
  const front = useRef<HTMLCanvasElement>(null)
  const motion = useRef({ level: 0.4, time: 0 })
  const moving = playing && !reducedMotion

  const draw = useCallback(
    (ms: number) => {
      const player = document.querySelector('[data-player-open]')
      const box = back.current?.getBoundingClientRect()
      if (!player || !box) return
      const bar = player.querySelector('[role="slider"]')?.getBoundingClientRect()
      const content = document.querySelector('#main > div')?.getBoundingClientRect()
      const bottom = player.getBoundingClientRect().top
      const scene = {
        width: box.width,
        height: bottom,
        margin: content ? content.left - box.left : 0,
        playheadX:
          bar && durationMs > 0 ? bar.left - box.left + (ms / durationMs) * bar.width : null,
        ...motion.current,
      }
      const edge = new Path2D()
      for (let x = -STEP; x <= box.width + STEP; x += STEP) {
        edge.lineTo(x, bottom - lightHeight(x, scene))
      }
      const area = new Path2D(edge)
      area.lineTo(box.width + STEP, bottom)
      area.lineTo(-STEP, bottom)
      area.closePath()
      const colour = (alpha: number) =>
        `oklch(0.75 0.16 ${String(Math.round(hue ?? ACCENT_HUE))} / ${String(alpha)})`

      for (const canvas of [back.current, front.current]) {
        const context = canvas?.getContext('2d')
        if (!canvas || !context) continue
        // One canvas pixel per CSS pixel: the light is soft, so more would not show.
        const width = Math.round(box.width)
        const isFront = canvas === front.current
        const height = isFront ? FRONT : Math.max(0, Math.round(bottom) - FRONT)
        const top = isFront ? Math.round(bottom) - FRONT : 0
        canvas.style.top = `${String(top)}px`
        canvas.style.height = `${String(height)}px`
        if (canvas.width !== width) canvas.width = width
        if (canvas.height !== height) canvas.height = height
        context.clearRect(0, 0, width, height)
        context.save()
        context.translate(0, -top)
        const fill = context.createLinearGradient(0, bottom, 0, bottom * 0.35)
        fill.addColorStop(0, colour(0.45))
        fill.addColorStop(1, colour(0.1))
        context.fillStyle = fill
        context.fill(area)
        // Wide and faint to narrow and bright: a glow without the cost of a blur.
        for (const [line, alpha] of [
          [22, 0.07],
          [12, 0.12],
          [6, 0.2],
          [2, 0.8],
        ] as const) {
          context.lineWidth = line
          context.strokeStyle = colour(alpha)
          context.stroke(edge)
        }
        context.restore()
      }
    },
    [durationMs, hue],
  )

  useEffect(() => {
    if (!moving) return
    let last = performance.now()
    let frame = requestAnimationFrame(function tick(now) {
      const ms = usePlayer.getState().scrubMs ?? currentTimeMs()
      const elapsed = Math.max(0, now - last)
      last = now
      const target = loudness(durationMs > 0 ? ms / durationMs : 0)
      motion.current.level = follow(motion.current.level, target, elapsed)
      motion.current.time += elapsed / 1000
      draw(ms)
      frame = requestAnimationFrame(tick)
    })
    return () => {
      cancelAnimationFrame(frame)
    }
  }, [moving, loudness, durationMs, draw])

  // Standing still, it is drawn again only when the playhead or the window changes.
  const trackId = track?.id
  useEffect(() => {
    if (moving || trackId === undefined) return
    const redraw = () => {
      draw(positionMs)
    }
    redraw()
    window.addEventListener('resize', redraw)
    return () => {
      window.removeEventListener('resize', redraw)
    }
  }, [moving, trackId, positionMs, draw])

  if (!track) return null
  const layer =
    'pointer-events-none fixed top-0 left-0 w-full transition-opacity duration-700 md:left-60 md:w-[calc(100%-15rem)]'
  const strength = hue === null ? 'opacity-0' : 'opacity-70 dark:opacity-60'
  return (
    <div aria-hidden="true" data-testid="stage-lights">
      <canvas ref={back} className={cn(layer, '-z-10', strength)} />
      <canvas ref={front} className={cn(layer, 'z-10', strength)} />
    </div>
  )
}
