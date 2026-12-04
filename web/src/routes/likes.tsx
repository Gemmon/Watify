import { useQuery } from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { listMyLikes, type Track } from '../api/generated'
import { Button } from '../components/ui/button'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'
import { playQueue } from '../player/controller'
import type { QueueTrack } from '../player/store'

export const Route = createFileRoute('/likes')({
  beforeLoad: () => {
    if (!isSignedIn()) redirect({ to: '/login', throw: true })
  },
  component: Likes,
})

/** Listen-event source for a list the listener made (D-042 sources). */
const SOURCE = 'playlist'
const PAGE_SIZE = 50

function toQueueTrack(track: Track): QueueTrack {
  return { id: track.id, title: track.title, coverUrl: track.media?.cover_512_url ?? null }
}

function Likes() {
  const likes = useQuery({
    queryKey: ['me', 'likes'],
    queryFn: async () =>
      (await listMyLikes({ query: { limit: PAGE_SIZE }, throwOnError: true })).data.items,
  })
  const tracks = (likes.data ?? []).map((liked) => toQueueTrack(liked.track))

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
      ) : tracks.length === 0 ? (
        <p className="mt-4">No liked tracks yet.</p>
      ) : (
        <>
          <Button
            className="mt-4"
            onClick={() => {
              playQueue(tracks, 0, SOURCE)
            }}
          >
            Play all
          </Button>
          <ul className="mt-4 divide-y divide-border" aria-label="Liked tracks">
            {tracks.map((track, index) => (
              <li key={track.id} className="flex items-center justify-between gap-4 py-2">
                <Link
                  to="/tracks/$trackId"
                  params={{ trackId: track.id }}
                  className="min-w-0 truncate underline-offset-4 hover:underline"
                >
                  {track.title}
                </Link>
                <Button
                  variant="outline"
                  aria-label={`Play ${track.title}`}
                  onClick={() => {
                    playQueue(tracks, index, SOURCE)
                  }}
                >
                  Play
                </Button>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  )
}
