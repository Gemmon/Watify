import { useCallback, useEffect, useMemo, useRef } from 'react'
import { ACCENT_HUE, useCoverHue } from '../lib/cover-hue'
import { useLights } from '../lib/lights'
import { usePrefersReducedMotion } from '../lib/reduced-motion'
import { useTheme } from '../lib/theme'
import { cn } from '../lib/utils'
import { currentTimeMs } from './controller'
import { EDGE, edgeHeight, FRONT, lightHeight, type Scene } from './light'
import { follow, loudnessOf } from './loudness'
import { usePeaks } from './use-peaks'
import { currentTrack, shownMs, usePlayer } from './store'

/** Width of one column of light, in px. */
const STEP = 2

const STRENGTH = {
  low: 'opacity-30 dark:opacity-20',
  medium: 'opacity-50 dark:opacity-35',
  high: 'opacity-75 dark:opacity-55',
} as const

let column: { hue: number; canvas: HTMLCanvasElement } | null = null

/**
 * One column of the glow, stretched to every height: full at the player and gone at the top,
 * so the light has no outline. Kept until the hue changes.
 */
function glowColumn(hue: number): HTMLCanvasElement | null {
  if (column?.hue === hue) return column.canvas
  const canvas = document.createElement('canvas')
  canvas.width = 1
  canvas.height = 256
  const context = canvas.getContext('2d')
  if (!context) return null
  const fade = context.createLinearGradient(0, 0, 0, canvas.height)
  for (let part = 0; part <= 1; part += 0.125) {
    const alpha = part ** 1.6
    fade.addColorStop(part, `oklch(0.75 0.16 ${String(Math.round(hue))} / ${String(alpha)})`)
  }
  context.fillStyle = fade
  context.fillRect(0, 0, 1, canvas.height)
  column = { hue, canvas }
  return canvas
}

/** The player's own upper edge, in its colours: a fill up to the wave and a line along it. */
function drawEdge(canvas: HTMLCanvasElement, scene: Scene) {
  const context = canvas.getContext('2d')
  if (!context) return
  const ratio = window.devicePixelRatio || 1
  const width = Math.round(scene.width * ratio)
  if (canvas.width !== width) canvas.width = width
  if (canvas.height !== Math.round(EDGE * ratio)) canvas.height = Math.round(EDGE * ratio)
  canvas.style.height = `${String(EDGE)}px`
  canvas.style.top = `${String(scene.height - EDGE)}px`
  const style = getComputedStyle(canvas)
  context.setTransform(ratio, 0, 0, ratio, 0, 0)
  context.clearRect(0, 0, scene.width, EDGE)
  context.beginPath()
  for (let x = -4; x <= scene.width + 4; x += 4) context.lineTo(x, EDGE - edgeHeight(x, scene))
  context.strokeStyle = style.getPropertyValue('--border')
  context.lineWidth = 2
  context.stroke()
  context.lineTo(scene.width + 4, EDGE)
  context.lineTo(-4, EDGE)
  context.fillStyle = style.getPropertyValue('--surface')
  context.fill()
}

/**
 * A soft light around the page in the hue of the cover (D-065): high at the sides, low
 * along the player, with a peak over the playhead and no outline. It moves with the loudness of the music and
 * stands still while paused and under prefers-reduced-motion. Decoration only. Two canvases
 * show one shape: the cards would hide the peak, and the tall sides would lie over the text.
 */
export function StageLights() {
  const track = usePlayer(currentTrack)
  const playing = usePlayer((state) => state.playing)
  const durationMs = usePlayer((state) => state.durationMs)
  const positionMs = usePlayer(shownMs)
  const reducedMotion = usePrefersReducedMotion()
  const hue = useCoverHue(track?.id ?? '', track?.coverUrl, track?.coverVersion)
  const peaks = usePeaks(track?.id)
  const loudness = useMemo(() => loudnessOf(peaks.data ?? null), [peaks.data])
  const back = useRef<HTMLCanvasElement>(null)
  const front = useRef<HTMLCanvasElement>(null)
  const edge = useRef<HTMLCanvasElement>(null)
  const motion = useRef({ level: 0.4, time: 0 })
  const dark = useTheme((state) => state.dark)
  const lights = useLights((state) => state.lights)
  const wave = useLights((state) => state.wave)
  const lit = lights !== 'off'
  const on = lit || wave
  const moving = on && playing && !reducedMotion

  const draw = useCallback(
    (ms: number) => {
      const player = document.querySelector('[data-player-open]')
      const box = (back.current ?? edge.current)?.getBoundingClientRect()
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
      if (edge.current) drawEdge(edge.current, scene)
      if (!back.current) return
      const glow = glowColumn(hue ?? ACCENT_HUE)
      if (!glow) return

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
        for (let x = 0; x < width; x += STEP) {
          // The light stands on the player's edge, also when it waves.
          const base = bottom - (edge.current ? edgeHeight(x + STEP / 2, scene) : 0)
          const rise = lightHeight(x + STEP / 2, scene)
          if (isFront || bottom - base + rise > FRONT) {
            context.drawImage(glow, x, base - rise - top, STEP, rise)
          }
        }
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

  // Standing still, it is drawn again only when the playhead or the layout changes.
  const trackId = track?.id
  useEffect(() => {
    if (!on || moving || trackId === undefined) return
    const redraw = () => {
      draw(positionMs)
    }
    redraw()
    // The measured elements, not the window: they can take their new size after its event.
    const sizes = new ResizeObserver(redraw)
    const measured = '#main, [data-player-open], [data-player-open] [role="slider"]'
    for (const element of document.querySelectorAll(measured)) sizes.observe(element)
    return () => {
      sizes.disconnect()
    }
    // `dark`: the edge reads its colours from CSS while it is drawn.
  }, [on, lit, wave, moving, trackId, positionMs, draw, dark])

  if (!track || !on) return null
  const layer =
    'pointer-events-none fixed top-0 left-0 w-full transition-opacity duration-700 md:left-60 md:w-[calc(100%-15rem)]'
  const strength = !lit || hue === null ? 'opacity-0' : STRENGTH[lights]
  return (
    <div aria-hidden="true" data-testid="stage-lights">
      {lit && (
        <>
          <canvas ref={back} className={cn(layer, '-z-10', strength)} />
          <canvas ref={front} className={cn(layer, 'z-10', strength)} />
        </>
      )}
      {wave && <canvas ref={edge} data-testid="player-edge" className={cn(layer, 'z-10')} />}
    </div>
  )
}
