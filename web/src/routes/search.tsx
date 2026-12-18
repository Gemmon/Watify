import { formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { createFileRoute, Link, useNavigate } from '@tanstack/react-router'
import { listGenres, search as searchApi } from '../api/generated'
import { EmptyState } from '../components/EmptyState'
import { SearchForm } from '../components/SearchForm'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'
import { parseSearch, type SearchParams } from '../lib/search-params'

const PAGE_SIZE = 20

export const Route = createFileRoute('/search')({
  validateSearch: parseSearch,
  component: SearchPage,
})

function SearchPage() {
  const { t } = useTranslation()
  const params = Route.useSearch()
  const navigate = useNavigate()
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
        onSearch={(search) => {
          void navigate({ to: '/search', search })
        }}
      />
      <Results params={params} />
    </>
  )
}

function Results({ params }: { params: SearchParams }) {
  const { t } = useTranslation()
  const results = useInfiniteQuery({
    queryKey: ['search', params],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await searchApi({
          query: {
            ...params,
            limit: PAGE_SIZE,
            ...(pageParam ? { cursor: pageParam } : {}),
          },
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.tracks.next_cursor ?? null,
  })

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
    <section aria-label={t('search.results')} className="mt-6">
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
          disabled={results.isFetchingNextPage}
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
