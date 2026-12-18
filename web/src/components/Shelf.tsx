import { useTranslation } from 'react-i18next'
import { useId, type ReactNode } from 'react'
import type { Track } from '../api/generated'
import { problemMessage } from '../lib/problem'
import { EmptyState } from './EmptyState'
import { TrackList } from './TrackList'

interface Props {
  title: string
  tracks: Track[] | undefined
  loading: boolean
  error: unknown
  /** Listen-event source of a play from the shelf: `recs:<shelf>`, `feed`, ... (D-058). */
  source: string
  /** Shown when the shelf is loaded and empty. */
  empty: ReactNode
}

/**
 * A titled group of tracks (a labelled region, so screen-reader users can jump between
 * shelves). Its list takes the arrow keys between rows. Impressions are logged by the API
 * when it serves a recommendation shelf (D-058); the client only sends the listen `source`.
 */
export function Shelf({ title, tracks, loading, error, source, empty }: Props) {
  const { t } = useTranslation()
  const headingId = useId()
  return (
    <section aria-labelledby={headingId} className="mt-8">
      <h2 id={headingId} className="text-xl font-semibold">
        {title}
      </h2>
      {loading ? (
        <p className="mt-2" role="status">
          {t('common.loading')}
        </p>
      ) : error ? (
        <p className="mt-2 text-danger" role="alert">
          {problemMessage(error)}
        </p>
      ) : !tracks || tracks.length === 0 ? (
        <div className="mt-3">
          <EmptyState icon="music" text={empty} />
        </div>
      ) : (
        <div className="mt-2">
          <TrackList tracks={tracks} label={title} source={source} />
        </div>
      )}
    </section>
  )
}
