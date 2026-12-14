/** The tempos the slider offers. */
export const BPM_DOMAIN = { min: 40, max: 220 } as const

/** The slider finds tracks this far below and above the chosen tempo (D-067). */
export const BPM_SPREAD = 10

/** Where the slider rests until a tempo is chosen. */
export const DEFAULT_TEMPO = 120

/** BPM limits as the address and the API have them; a missing one is no limit on that side. */
export interface BpmRange {
  min?: number | undefined
  max?: number | undefined
}

export function rangeAround(tempo: number): { min: number; max: number } {
  return { min: tempo - BPM_SPREAD, max: tempo + BPM_SPREAD }
}

/** The slider's place for a range, also for one it did not make (an older link); null without one. */
export function tempoOf({ min, max }: BpmRange): number | null {
  const low = min ?? max
  const high = max ?? min
  if (low === undefined || high === undefined) return null
  const middle = Math.round((low + high) / 2)
  return Math.min(BPM_DOMAIN.max, Math.max(BPM_DOMAIN.min, middle))
}

/** Human text for BPM limits. */
export function bpmLabel({ min, max }: BpmRange): string {
  if (min !== undefined && max !== undefined) return `${String(min)} to ${String(max)} BPM`
  if (min !== undefined) return `${String(min)} BPM and up`
  if (max !== undefined) return `up to ${String(max)} BPM`
  return 'Any BPM'
}

/** Human text next to the slider: the tempo and its spread, or the limits of an older link. */
export function tempoLabel(range: BpmRange): string {
  const tempo = tempoOf(range)
  if (tempo === null) return bpmLabel(range)
  const around = rangeAround(tempo)
  return around.min === range.min && around.max === range.max
    ? `${String(tempo)} BPM ±${String(BPM_SPREAD)}`
    : bpmLabel(range)
}
