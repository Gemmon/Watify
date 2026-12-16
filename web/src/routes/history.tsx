import { useInfiniteQuery } from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { listMyHistory } from '../api/generated'
import { EmptyState } from '../components/EmptyState'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { groupByDay, timeOfDay } from '../lib/history'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'

export const Route = createFileRoute('/history')({
  beforeLoad: () => {
    if (!isSignedIn()) redirect({ to: '/login', throw: true })
  },
  component: History,
})

/** Listen-event source for a list the listener made (D-042 sources), as on the likes page. */
const SOURCE = 'playlist'
const PAGE_SIZE = 50

/** What the listener played in the last 180 days, newest first, by day (#112, D-068). */
function History() {
  const history = useInfiniteQuery({
    queryKey: ['me', 'history'],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await listMyHistory({
          query: { limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) },
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
  })
  const days = groupByDay(history.data?.pages.flatMap((page) => page.items) ?? [])

  return (
    <>
      <h1 className="text-3xl font-bold">Listening history</h1>
      <p className="mt-2 text-sm text-muted-foreground">
        Only you see it. It covers the last 180 days.
      </p>
      {history.isPending ? (
        <p className="mt-4" role="status">
          Loading…
        </p>
      ) : history.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(history.error)}
        </p>
      ) : days.length === 0 ? (
        <div className="mt-4">
          <EmptyState icon="history" text="Nothing here yet. Tracks you play will show up here.">
            <Button asChild variant="outline">
              <Link to="/browse">Browse music</Link>
            </Button>
          </EmptyState>
        </div>
      ) : (
        <>
          {days.map((day) => (
            <section key={day.key} aria-labelledby={`day-${day.key}`} className="mt-6">
              <h2 id={`day-${day.key}`} className="mb-3 text-lg font-semibold">
                {day.label}
              </h2>
              <TrackList
                tracks={day.entries.map((entry) => entry.track)}
                label={`Played: ${day.label}`}
                source={SOURCE}
                actions={(_, index) => {
                  const playedAt = day.entries[index]?.played_at
                  return playedAt ? (
                    <time
                      dateTime={playedAt}
                      className="text-sm text-muted-foreground tabular-nums"
                    >
                      {timeOfDay(playedAt)}
                    </time>
                  ) : null
                }}
              />
            </section>
          ))}
          {history.hasNextPage && (
            <Button
              variant="outline"
              className="mt-4"
              disabled={history.isFetchingNextPage}
              onClick={() => {
                void history.fetchNextPage()
              }}
            >
              {history.isFetchingNextPage ? 'Loading…' : 'Show more'}
            </Button>
          )}
        </>
      )}
    </>
  )
}
