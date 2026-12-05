import type { AnalysisStatus } from '../api/generated'

/**
 * What to say while a track has no analysis results: the analysis is its own job after the
 * track is ready (D-051), so the track plays and can be published meanwhile.
 */
export function AnalysisNote({
  status,
  analysing,
  gaveUp = false,
}: {
  status: AnalysisStatus
  analysing: boolean
  gaveUp?: boolean
}) {
  if (status === 'failed') {
    return (
      <p className="text-sm text-muted-foreground" data-testid="analysis-failed">
        BPM, key and genre could not be detected for this track.
      </p>
    )
  }
  if (!analysing) return null
  return (
    <p role="status" aria-live="polite" className="text-sm" data-testid="analysis-pending">
      {gaveUp
        ? 'Analysis is taking longer than usual. BPM, key and genre appear on the track page when it is done.'
        : 'Analysing… BPM, key and genre appear here when the analysis is done.'}
    </p>
  )
}
