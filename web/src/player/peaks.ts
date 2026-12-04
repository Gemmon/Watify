import { getTrack } from '../api/generated'

/** Peaks JSON (D-018): about 1,000 values in 0..1. Anything else draws a flat line. */
export function parsePeaks(value: unknown): number[] | null {
  if (!Array.isArray(value) || value.length === 0) return null
  return value.every((v) => typeof v === 'number' && Number.isFinite(v))
    ? (value as number[])
    : null
}

export async function loadPeaks(trackId: string): Promise<number[] | null> {
  const { data } = await getTrack({ path: { track_id: trackId }, throwOnError: true })
  const url = data.media?.peaks_url
  if (!url) return null
  const response = await fetch(url)
  if (!response.ok) return null
  return parsePeaks(await response.json())
}

/** One value per bar: the loudest peak in its slice. */
export function barHeights(peaks: number[] | null, bars: number): number[] {
  if (bars <= 0) return []
  if (!peaks) return new Array<number>(bars).fill(0.08)
  return Array.from({ length: bars }, (_, bar) => {
    const from = Math.floor((bar * peaks.length) / bars)
    const to = Math.max(from + 1, Math.floor(((bar + 1) * peaks.length) / bars))
    return Math.max(0.04, ...peaks.slice(from, to))
  })
}
