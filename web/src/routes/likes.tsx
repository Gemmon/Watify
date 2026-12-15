import { useQuery } from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { listMyLikes } from '../api/generated'
import { EmptyState } from '../components/EmptyState'
import { PlayAllButton } from '../components/PlayAllButton'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'

export const Route = createFileRoute('/likes')({
  beforeLoad: () => {
    if (!isSignedIn()) redirect({ to: '/login', throw: true })
  },
  component: Likes,
})

/** Listen-event source for a list the listener made (D-042 sources). */
const SOURCE = 'playlist'
const PAGE_SIZE = 50

function Likes() {
  const likes = useQuery({
    queryKey: ['me', 'likes'],
    queryFn: async () =>
      (await listMyLikes({ query: { limit: PAGE_SIZE }, throwOnError: true })).data.items,
  })
  const liked = (likes.data ?? []).map((like) => like.track)

  return (
    <>
      <h1 className="text-3xl font-bold">Liked tracks</h1>
      {likes.isPending ? (
        <p className="mt-4" role="status">
          Loading…
        </p>
      ) : likes.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(likes.error)}
        </p>
      ) : liked.length === 0 ? (
        <div className="mt-4">
          <EmptyState icon="heart" text="No liked tracks yet. Press the heart on a track you like.">
            <Button asChild variant="outline">
              <Link to="/browse">Browse music</Link>
            </Button>
          </EmptyState>
        </div>
      ) : (
        <>
          <div className="mt-4">
            <PlayAllButton tracks={liked} source={SOURCE} />
          </div>
          <div className="mt-4">
            <TrackList tracks={liked} label="Liked tracks" source={SOURCE} />
          </div>
        </>
      )}
    </>
  )
}
