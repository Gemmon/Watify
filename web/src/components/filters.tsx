import { useTranslation } from 'react-i18next'
import { useEffect, useId, useRef, useState } from 'react'
import { BPM_DOMAIN, DEFAULT_TEMPO, tempoLabel } from '../lib/bpm-range'
import { cn } from '../lib/utils'
import { setTempoTick, stopTicking, tickAt, useTempoTick } from '../player/tempo-tick'
import { IconButton } from './ui/icon-button'
import { Label } from './ui/label'
import { Select } from './ui/select'

export function SelectField({
  label,
  value,
  onChange,
  options,
  disabled,
}: {
  label: string
  value: string
  onChange: (value: string) => void
  options: { value: string; label: string }[]
  disabled?: boolean
}) {
  const id = useId()
  return (
    <div>
      <Label htmlFor={id}>{label}</Label>
      <Select
        id={id}
        value={value}
        disabled={disabled}
        onChange={(event) => {
          onChange(event.target.value)
        }}
      >
        {options.map((option) => (
          <option key={option.value} value={option.value}>
            {option.label}
          </option>
        ))}
      </Select>
    </div>
  )
}

/**
 * One slider that looks around a tempo, and "Any BPM" for no tempo filter (D-067).
 * Moving the slider turns "Any BPM" off; turning that off by hand takes the tempo it rests on.
 * While the slider moves, it ticks quietly in the chosen tempo.
 */
export function TempoField({
  tempo,
  onChange,
}: {
  /** null is any tempo. */
  tempo: number | null
  onChange: (tempo: number | null) => void
}) {
  const { t } = useTranslation()
  const sliderId = useId()
  // Where the slider waits while "Any BPM" is on, so that turning it off brings the tempo back.
  const [resting, setResting] = useState(DEFAULT_TEMPO)
  const value = tempo ?? resting
  const label = tempoLabel(tempo)
  const ticks = useTempoTick((state) => state.on)
  const held = useRef(false)

  useEffect(() => {
    // On the window: the pointer may be let go outside the slider.
    const release = () => {
      if (!held.current) return
      held.current = false
      stopTicking()
    }
    window.addEventListener('pointerup', release)
    window.addEventListener('pointercancel', release)
    return () => {
      window.removeEventListener('pointerup', release)
      window.removeEventListener('pointercancel', release)
      stopTicking()
    }
  }, [])

  return (
    <div>
      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
        <Label htmlFor={sliderId} className="mb-0">
          {t('filters.tempo')}
        </Label>
        <label className="flex items-center gap-2 text-sm">
          <input
            type="checkbox"
            checked={tempo === null}
            onChange={(event) => {
              setResting(value)
              onChange(event.target.checked ? null : value)
            }}
            className="size-4 accent-primary"
          />
          {t('filters.anyBpm')}
        </label>
      </div>
      <div className="mt-1 flex items-center gap-2">
        <input
          id={sliderId}
          type="range"
          min={BPM_DOMAIN.min}
          max={BPM_DOMAIN.max}
          step={1}
          value={value}
          aria-valuetext={label}
          onChange={(event) => {
            const next = Number(event.target.value)
            onChange(next)
            tickAt(next, held.current)
          }}
          onPointerDown={() => {
            held.current = true
          }}
          onBlur={stopTicking}
          className={cn('min-w-0 flex-1 accent-primary', tempo === null && 'opacity-60')}
        />
        <IconButton
          icon={ticks ? 'volume' : 'muted'}
          label={ticks ? t('filters.turnTempoTickingOff') : t('filters.turnTempoTickingOn')}
          variant="ghost"
          onClick={() => {
            setTempoTick(!ticks)
          }}
        />
      </div>
      <p className="text-sm text-muted-foreground" data-testid="tempo-text">
        {label}
      </p>
    </div>
  )
}
