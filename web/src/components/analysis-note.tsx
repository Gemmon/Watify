import { useTranslation } from 'react-i18next'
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
  const { t } = useTranslation()
  if (status === 'failed') {
    return (
      <p className="text-sm text-muted-foreground" data-testid="analysis-failed">
        {t('analysisNote.bpmKeyAndGenreCouldNotBe')}
      </p>
    )
  }
  if (!analysing) return null
  return (
    <p role="status" aria-live="polite" className="text-sm" data-testid="analysis-pending">
      {gaveUp
        ? t('analysisNote.analysisIsTakingLongerThanUsualBpm')
        : t('analysisNote.analysingBpmKeyAndGenreAppearHere')}
    </p>
  )
}
