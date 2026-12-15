import { useQuery } from '@tanstack/react-query'
import { loadPeaks } from './peaks'

export function usePeaks(trackId: string | undefined) {
  return useQuery({
    queryKey: ['track-peaks', trackId],
    enabled: trackId !== undefined,
    queryFn: () => loadPeaks(trackId ?? ''),
    staleTime: 30 * 60_000,
  })
}
