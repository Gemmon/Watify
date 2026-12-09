/** The slider covers this BPM range; a thumb at its end means "no limit" on that side. */
export const BPM_DOMAIN = { min: 40, max: 220 } as const

/** Human text for a chosen BPM range. */
export function describeBpmRange(min: number, max: number): string {
  const low = min > BPM_DOMAIN.min
  const high = max < BPM_DOMAIN.max
  if (low && high) return `${String(min)} to ${String(max)} BPM`
  if (low) return `${String(min)} BPM and up`
  if (high) return `up to ${String(max)} BPM`
  return 'any BPM'
}
