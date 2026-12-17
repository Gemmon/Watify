import type { TrackStats } from '../api/generated'
import { formatCompactCount, formatTrackCount } from '../lib/track-counts'

export function TrackCounts({ stats, compact = false }: { stats: TrackStats; compact?: boolean }) {
  const plays = formatTrackCount(stats.plays, 'play')
  const likes = formatTrackCount(stats.likes, 'like')
  if (compact) {
    return (
      <span className="whitespace-nowrap" data-testid="track-counts">
        <span aria-hidden="true">
          {formatCompactCount(stats.plays)} {stats.plays === 1 ? 'play' : 'plays'} ·{' '}
          {formatCompactCount(stats.likes)} {stats.likes === 1 ? 'like' : 'likes'}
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
        <p>Counted once a day</p>
      </details>
      <span aria-hidden="true">·</span>
      <span aria-live="polite">{likes}</span>
    </div>
  )
}
