/** The slider covers this BPM range; a thumb at its end means "no limit" on that side. */
export const BPM_DOMAIN = { min: 40, max: 220 } as const

/** Human text for BPM limits; a missing one is no limit on that side. */
export function bpmLabel(min: number | undefined, max: number | undefined): string {
  if (min !== undefined && max !== undefined) return `${String(min)} to ${String(max)} BPM`
  if (min !== undefined) return `${String(min)} BPM and up`
  if (max !== undefined) return `up to ${String(max)} BPM`
  return 'any BPM'
}

/** Human text for a range chosen on the slider. */
export function describeBpmRange(min: number, max: number): string {
  return bpmLabel(min > BPM_DOMAIN.min ? min : undefined, max < BPM_DOMAIN.max ? max : undefined)
}
