import { keepPreviousData, useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { listGenres } from '../api/generated'
import { EmptyState } from '../components/EmptyState'
import { SearchForm, type OnSearch } from '../components/SearchForm'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { formatNumber } from '../lib/format'
import { problemMessage } from '../lib/problem'
import type { SearchParams } from '../lib/search-params'
import { searchQuery } from '../lib/search-query'

/** The search page: `params` is the address, `onSearch` changes it. */
export function SearchPage({ params, onSearch }: { params: SearchParams; onSearch: OnSearch }) {
  const { t } = useTranslation()
  const genres = useQuery({
    queryKey: ['genres'],
    queryFn: async () => (await listGenres({ throwOnError: true })).data.genres,
  })
  return (
    <>
      <h1 className="text-3xl font-bold">{t('common.search')}</h1>
      <SearchForm
        params={params}
        genres={(genres.data ?? []).map((entry) => entry.genre)}
        onSearch={onSearch}
      />
      <Results params={params} />
    </>
  )
}

function Results({ params }: { params: SearchParams }) {
  const { t } = useTranslation()
  // The results on screen stay while the next ones load: typing must not flash "Searching…".
  const results = useInfiniteQuery({ ...searchQuery(params), placeholderData: keepPreviousData })

  if (results.isPending) {
    return (
      <p className="mt-6" role="status">
        {t('search.searching')}
      </p>
    )
  }
  if (results.isError) {
    return (
      <p className="mt-6 text-danger" role="alert">
        {problemMessage(results.error)}
      </p>
    )
  }
  const tracks = results.data.pages.flatMap((page) => page.tracks.items)
  const users = results.data.pages[0]?.users ?? []
  return (
    <section aria-label={t('search.results')} aria-busy={results.isFetching} className="mt-6">
      {users.length > 0 && (
        <>
          <h2 className="text-xl font-semibold">{t('search.people')}</h2>
          <ul aria-label={t('search.people')} className="mt-2 flex flex-wrap gap-3">
            {users.map((user) => (
              <li key={user.id}>
                <Link
                  to="/users/$userId"
                  params={{ userId: user.id }}
                  className="text-primary underline underline-offset-4"
                >
                  {user.display_name}
                </Link>
              </li>
            ))}
          </ul>
        </>
      )}
      <h2 className="mt-4 text-xl font-semibold">{t('common.tracks')}</h2>
      {tracks.length === 0 ? (
        <div className="mt-3">
          <EmptyState icon="search" text={t('search.empty')} />
        </div>
      ) : (
        <>
          <p className="sr-only" role="status">
            {t('search.tracksShown', { count: tracks.length, number: formatNumber(tracks.length) })}
          </p>
          <div className="mt-2">
            <TrackList tracks={tracks} label={t('search.searchResults')} source="search" />
          </div>
        </>
      )}
      {results.hasNextPage && (
        <Button
          variant="outline"
          className="mt-4"
          disabled={results.isFetchingNextPage || results.isPlaceholderData}
          onClick={() => {
            void results.fetchNextPage()
          }}
        >
          {t('common.showMore')}
        </Button>
      )}
    </section>
  )
}
