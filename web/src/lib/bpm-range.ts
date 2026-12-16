/** The tempos the slider offers. */
export const BPM_DOMAIN = { min: 40, max: 220 } as const

/** The slider finds tracks this far below and above the chosen tempo (D-067). */
export const BPM_SPREAD = 10

/** Where the slider rests until a tempo is chosen. */
export const DEFAULT_TEMPO = 120

export function rangeAround(tempo: number): { min: number; max: number } {
  return { min: tempo - BPM_SPREAD, max: tempo + BPM_SPREAD }
}

/** The tempo in the middle of two limits, or at the only one; null without limits. */
export function tempoOf(min: number | undefined, max: number | undefined): number | null {
  const low = min ?? max
  const high = max ?? min
  if (low === undefined || high === undefined) return null
  const middle = Math.round((low + high) / 2)
  return Math.min(BPM_DOMAIN.max, Math.max(BPM_DOMAIN.min, middle))
}

/** The tempo in words, for the text by the slider. */
export function tempoLabel(tempo: number | null): string {
  return tempo === null ? 'Any BPM' : `${String(tempo)} BPM ±${String(BPM_SPREAD)}`
}

/** The limits around a tempo in words, for the chip. */
export function rangeLabel(tempo: number): string {
  const { min, max } = rangeAround(tempo)
  return `${String(min)} to ${String(max)} BPM`
}
