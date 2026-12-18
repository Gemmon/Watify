import { useTranslation } from 'react-i18next'
import type { TrackStats } from '../api/generated'
import { formatTrackCount } from '../lib/track-counts'

export function TrackCounts({ stats, compact = false }: { stats: TrackStats; compact?: boolean }) {
  const { t } = useTranslation()
  const plays = formatTrackCount(stats.plays, 'play')
  const likes = formatTrackCount(stats.likes, 'like')
  if (compact) {
    return (
      <span className="wrap-anywhere" data-testid="track-counts">
        <span aria-hidden="true">
          {formatTrackCount(stats.plays, 'play', true)} ·{' '}
          {formatTrackCount(stats.likes, 'like', true)}
        </span>
        <span className="sr-only">
          {plays}, {likes}
        </span>
      </span>
    )
  }
  return (
    <div
      className="flex items-start gap-1.5 text-sm text-muted-foreground"
      data-testid="track-counts"
    >
      <details>
        <summary className="cursor-pointer rounded-sm underline decoration-dotted underline-offset-4 focus-visible:outline-2 focus-visible:outline-primary">
          {plays}
        </summary>
        <p>{t('trackCounts.countedOnceADay')}</p>
      </details>
      <span aria-hidden="true">·</span>
      <span aria-live="polite">{likes}</span>
    </div>
  )
}
