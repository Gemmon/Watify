import { useQuery } from '@tanstack/react-query'
import { createFileRoute, redirect } from '@tanstack/react-router'
import { listMyLikes } from '../api/generated'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'
import { toQueueTrack } from '../lib/tracks'
import { playQueue } from '../player/controller'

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
      <h1 className="text-2xl font-semibold">Liked tracks</h1>
      {likes.isPending ? (
        <p className="mt-4" role="status">
          Loading…
        </p>
      ) : likes.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(likes.error)}
        </p>
      ) : liked.length === 0 ? (
        <p className="mt-4">No liked tracks yet.</p>
      ) : (
        <>
          <Button
            className="mt-4"
            onClick={() => {
              playQueue(liked.map(toQueueTrack), 0, SOURCE)
            }}
          >
            Play all
          </Button>
          <div className="mt-4">
            <TrackList tracks={liked} label="Liked tracks" source={SOURCE} />
          </div>
        </>
      )}
    </>
  )
}
