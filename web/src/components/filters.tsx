import { useId, useState } from 'react'
import {
  BPM_DOMAIN,
  DEFAULT_TEMPO,
  rangeAround,
  tempoLabel,
  tempoOf,
  type BpmRange,
} from '../lib/bpm-range'
import { cn } from '../lib/utils'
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
 * Moving the slider turns "Any BPM" off; a range from an older link stays until it is moved.
 */
export function TempoField({
  range,
  onChange,
}: {
  range: BpmRange
  onChange: (range: BpmRange) => void
}) {
  const sliderId = useId()
  const tempo = tempoOf(range)
  // Where the slider waits while "Any BPM" is on, so that turning it off brings the tempo back.
  const [resting, setResting] = useState(DEFAULT_TEMPO)
  const value = tempo ?? resting
  const label = tempoLabel(range)
  return (
    <div>
      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
        <Label htmlFor={sliderId} className="mb-0">
          Tempo
        </Label>
        <label className="flex items-center gap-2 text-sm">
          <input
            type="checkbox"
            checked={tempo === null}
            onChange={(event) => {
              setResting(value)
              onChange(event.target.checked ? {} : rangeAround(value))
            }}
            className="size-4 accent-primary"
          />
          Any BPM
        </label>
      </div>
      <input
        id={sliderId}
        type="range"
        min={BPM_DOMAIN.min}
        max={BPM_DOMAIN.max}
        step={1}
        value={value}
        aria-valuetext={label}
        onChange={(event) => {
          onChange(rangeAround(Number(event.target.value)))
        }}
        className={cn('mt-2 w-full accent-primary', tempo === null && 'opacity-60')}
      />
      <p className="mt-1 text-sm text-muted-foreground" data-testid="tempo-text">
        {label}
      </p>
    </div>
  )
}
