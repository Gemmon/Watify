import { useEffect, useId, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { formatNumber } from '../lib/format'
import { cn } from '../lib/utils'
import {
  bpmAtSpeed,
  formatSpeed,
  MAX_SPEED,
  MIN_SPEED,
  setPlaybackSpeed,
  SPEED_STEP,
  usePlaybackSpeed,
} from './speed'

function formatBpmShown(bpm: number) {
  return formatNumber(bpm, { maximumFractionDigits: 1 })
}

const BUTTON =
  'flex h-10 min-w-14 items-center justify-center rounded-full px-2 text-sm font-semibold tabular-nums text-muted-foreground transition-colors hover:bg-muted hover:text-foreground'

/**
 * The playback speed (D-085): a button with the speed that opens a slider, 0.5× to 2×,
 * with the tempo heard for the current track. The speed holds for every track.
 */
export function SpeedControl({ bpm }: { bpm: number | null | undefined }) {
  const { t } = useTranslation()
  const speed = usePlaybackSpeed((state) => state.speed)
  const [open, setOpen] = useState(false)
  const root = useRef<HTMLDivElement>(null)
  const panelId = useId()
  const sliderId = useId()

  useEffect(() => {
    if (!open) return
    const onPointerDown = (event: PointerEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false)
    }
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return
      setOpen(false)
      root.current?.querySelector<HTMLButtonElement>('button')?.focus()
    }
    document.addEventListener('pointerdown', onPointerDown)
    document.addEventListener('keydown', onKeyDown)
    return () => {
      document.removeEventListener('pointerdown', onPointerDown)
      document.removeEventListener('keydown', onKeyDown)
    }
  }, [open])

  const changed = speed !== 1
  return (
    <div ref={root} className="relative">
      <button
        type="button"
        aria-label={t('speed.playbackSpeedValue', { value: formatSpeed(speed) })}
        aria-expanded={open}
        aria-controls={panelId}
        onClick={() => {
          setOpen(!open)
        }}
        className={cn(BUTTON, changed && 'bg-muted text-primary hover:text-primary')}
      >
        {formatSpeed(speed)}
      </button>
      {open && (
        <div
          id={panelId}
          role="group"
          aria-label={t('speed.playbackSpeed')}
          className="absolute bottom-full left-1/2 z-20 mb-2 w-64 -translate-x-1/2 rounded-2xl border border-border bg-surface p-4 shadow-xl"
        >
          <div className="flex items-baseline justify-between gap-2">
            <label htmlFor={sliderId} className="text-sm font-semibold">
              {t('speed.speed')}
            </label>
            <output htmlFor={sliderId} className="text-sm tabular-nums">
              {formatSpeed(speed)}
            </output>
          </div>
          <input
            id={sliderId}
            type="range"
            min={MIN_SPEED}
            max={MAX_SPEED}
            step={SPEED_STEP}
            value={speed}
            aria-valuetext={formatSpeed(speed)}
            onChange={(event) => {
              setPlaybackSpeed(Number(event.target.value))
            }}
            className="mt-2 w-full accent-primary"
          />
          <p className="mt-2 text-sm text-muted-foreground" data-testid="speed-bpm">
            {bpm != null
              ? changed
                ? t('speed.bpmPlaysAt', {
                    bpm: formatBpmShown(bpm),
                    heard: formatBpmShown(bpmAtSpeed(bpm, speed)),
                  })
                : t('speed.bpmAsRecorded', { bpm: formatBpmShown(bpm) })
              : t('speed.noTempo')}
          </p>
          <button
            type="button"
            disabled={!changed}
            onClick={() => {
              setPlaybackSpeed(1)
            }}
            className="mt-3 text-sm font-semibold text-primary underline-offset-4 hover:underline disabled:pointer-events-none disabled:opacity-40"
          >
            {t('speed.backToNormal')}
          </button>
        </div>
      )}
    </div>
  )
}
