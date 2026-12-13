import { useId } from 'react'
import { BPM_DOMAIN, describeBpmRange } from '../lib/bpm-range'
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

/** Two labelled sliders (a keyboard reaches both with Tab, arrows move by one) and the range in words. */
export function BpmRange({
  min,
  max,
  onMin,
  onMax,
}: {
  min: number
  max: number
  onMin: (value: number) => void
  onMax: (value: number) => void
}) {
  const minId = useId()
  const maxId = useId()
  return (
    <fieldset>
      <legend className="text-sm font-medium">BPM range</legend>
      <div className="mt-1 grid grid-cols-2 gap-3">
        <div>
          <Label htmlFor={minId}>Minimum BPM</Label>
          <input
            id={minId}
            type="range"
            min={BPM_DOMAIN.min}
            max={BPM_DOMAIN.max}
            step={1}
            value={min}
            onChange={(event) => {
              const value = Number(event.target.value)
              onMin(value)
              if (value > max) onMax(value)
            }}
            className="w-full accent-primary"
          />
        </div>
        <div>
          <Label htmlFor={maxId}>Maximum BPM</Label>
          <input
            id={maxId}
            type="range"
            min={BPM_DOMAIN.min}
            max={BPM_DOMAIN.max}
            step={1}
            value={max}
            onChange={(event) => {
              const value = Number(event.target.value)
              onMax(value)
              if (value < min) onMin(value)
            }}
            className="w-full accent-primary"
          />
        </div>
      </div>
      <p className="mt-1 text-sm text-muted-foreground" data-testid="bpm-range-text">
        {describeBpmRange(min, max)}
      </p>
    </fieldset>
  )
}
