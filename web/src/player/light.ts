import { useQuery } from '@tanstack/react-query'
import type { CSSProperties } from 'react'
import { ACCENT_HUE } from '../lib/cover-hue'
import { loadPeaks } from './peaks'

export function usePeaks(trackId: string | undefined) {
  return useQuery({
    queryKey: ['track-peaks', trackId],
    enabled: trackId !== undefined,
    queryFn: () => loadPeaks(trackId ?? ''),
    staleTime: 30 * 60_000,
  })
}

/**
 * A cone of light standing on the middle of the box's lower edge (D-065). Only the hue comes
 * from the cover; one lightness for every cover keeps what lies over it readable.
 */
export function coneStyle(hue: number | null, spreadDeg: number): CSSProperties {
  const colour = `oklch(0.75 0.16 ${String(Math.round(hue ?? ACCENT_HUE))})`
  const fade = 'radial-gradient(farthest-side at 50% 100%, black 15%, transparent)'
  return {
    background: `conic-gradient(from ${String(-spreadDeg)}deg at 50% 100%, transparent, ${colour} ${String(spreadDeg)}deg, transparent ${String(2 * spreadDeg)}deg)`,
    maskImage: fade,
    WebkitMaskImage: fade,
    transformOrigin: '50% 100%',
  }
}
