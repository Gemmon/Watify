import { formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { listBpmBuckets, listGenres, listTracks } from '../api/generated'
import { EmptyState } from '../components/EmptyState'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'
import { parseBrowse, type BrowseParams } from '../lib/search-params'

export const Route = createFileRoute('/browse')({
  validateSearch: parseBrowse,
  component: Browse,
})

const PAGE_SIZE = 20
const linkClass =
  'inline-block rounded-full border border-border bg-surface px-3 py-1 transition-colors hover:bg-muted data-[current=true]:border-foreground data-[current=true]:bg-foreground data-[current=true]:text-background'

/** Genre and BPM browse (D-020): the genre tree and BPM buckets narrow one list of tracks. */
function Browse() {
  const { t } = useTranslation()
  const params = Route.useSearch()
  const genres = useQuery({
    queryKey: ['genres'],
    queryFn: async () => (await listGenres({ throwOnError: true })).data.genres,
  })
  const buckets = useQuery({
    queryKey: ['bpm-buckets', params.genre ?? null, params.style ?? null],
    queryFn: async () =>
      (
        await listBpmBuckets({
          query: {
            ...(params.genre ? { genre: params.genre } : {}),
            ...(params.style ? { style: params.style } : {}),
          },
          throwOnError: true,
        })
      ).data.buckets,
  })
  const styles = genres.data?.find((entry) => entry.genre === params.genre)?.styles ?? []

  return (
    <>
      <h1 className="text-3xl font-bold">{t('browse.browse')}</h1>
      <nav aria-label={t('browse.genres')} className="mt-4">
        <h2 className="text-xl font-semibold">{t('browse.genres')}</h2>
        <ul className="mt-2 flex flex-wrap gap-2 text-sm">
          <li>
            <Link
              to="/browse"
              search={{
                ...(params.bpm_min !== undefined ? { bpm_min: params.bpm_min } : {}),
                ...(params.bpm_max !== undefined ? { bpm_max: params.bpm_max } : {}),
              }}
              data-current={!params.genre}
              className={linkClass}
            >
              {t('browse.allGenres')}
            </Link>
          </li>
          {(genres.data ?? []).map((entry) => (
            <li key={entry.genre}>
              <Link
                to="/browse"
                search={{
                  genre: entry.genre,
                  ...(params.bpm_min !== undefined ? { bpm_min: params.bpm_min } : {}),
                  ...(params.bpm_max !== undefined ? { bpm_max: params.bpm_max } : {}),
                }}
                data-current={params.genre === entry.genre && !params.style}
                className={linkClass}
              >
                {entry.genre} ({formatNumber(entry.track_count)})
              </Link>
            </li>
          ))}
        </ul>
      </nav>
      {params.genre && styles.length > 0 && (
        <nav aria-label={t('browse.styles')} className="mt-4">
          <h2 className="text-xl font-semibold">
            {t('browse.stylesIn')} {params.genre}
          </h2>
          <ul className="mt-2 flex flex-wrap gap-2 text-sm">
            {styles.map((entry) => (
              <li key={entry.style}>
                <Link
                  to="/browse"
                  search={{ genre: params.genre, style: entry.style }}
                  data-current={params.style === entry.style}
                  className={linkClass}
                >
                  {entry.style} ({formatNumber(entry.track_count)})
                </Link>
              </li>
            ))}
          </ul>
        </nav>
      )}
      <nav aria-label={t('browse.bpm')} className="mt-4">
        <h2 className="text-xl font-semibold">{t('browse.bpm')}</h2>
        <ul className="mt-2 flex flex-wrap gap-2 text-sm">
          <li>
            <Link
              to="/browse"
              search={{
                ...(params.genre ? { genre: params.genre } : {}),
                ...(params.style ? { style: params.style } : {}),
              }}
              data-current={params.bpm_min === undefined && params.bpm_max === undefined}
              className={linkClass}
            >
              {t('browse.anyBpm')}
            </Link>
          </li>
          {(buckets.data ?? []).map((bucket) => (
            <li key={bucket.label}>
              <Link
                to="/browse"
                search={{
                  ...(params.genre ? { genre: params.genre } : {}),
                  ...(params.style ? { style: params.style } : {}),
                  ...(bucket.bpm_min != null ? { bpm_min: bucket.bpm_min } : {}),
                  ...(bucket.bpm_max != null ? { bpm_max: bucket.bpm_max } : {}),
                }}
                data-current={
                  (bucket.bpm_min ?? undefined) === params.bpm_min &&
                  (bucket.bpm_max ?? undefined) === params.bpm_max
                }
                className={linkClass}
              >
                {bucket.label} ({formatNumber(bucket.track_count)})
              </Link>
            </li>
          ))}
        </ul>
      </nav>
      <BrowseResults params={params} />
    </>
  )
}

function BrowseResults({ params }: { params: BrowseParams }) {
  const { t } = useTranslation()
  const tracks = useInfiniteQuery({
    queryKey: ['browse', params],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await listTracks({
          query: { ...params, limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) },
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
  })
  if (tracks.isPending) {
    return (
      <p className="mt-6" role="status">
        {t('common.loading')}
      </p>
    )
  }
  if (tracks.isError) {
    return (
      <p className="mt-6 text-danger" role="alert">
        {problemMessage(tracks.error)}
      </p>
    )
  }
  const items = tracks.data.pages.flatMap((page) => page.items)
  return (
    <section aria-label={t('common.tracks')} className="mt-6">
      <h2 className="text-xl font-semibold">{t('common.tracks')}</h2>
      {items.length === 0 ? (
        <div className="mt-3">
          <EmptyState icon="music" text={t('browse.empty')} />
        </div>
      ) : (
        <div className="mt-2">
          <TrackList tracks={items} label={t('browse.browseResults')} source="search" />
        </div>
      )}
      {tracks.hasNextPage && (
        <Button
          variant="outline"
          className="mt-4"
          disabled={tracks.isFetchingNextPage}
          onClick={() => {
            void tracks.fetchNextPage()
          }}
        >
          {t('common.showMore')}
        </Button>
      )}
    </section>
  )
}
