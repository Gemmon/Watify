import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { listUserPlaylists, listUserTracks } from '../api/generated'
import { FollowButton } from '../components/TrackActions'
import { Avatar } from '../components/Avatar'
import { PlaylistGrid } from '../components/PlaylistGrid'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { useCurrentUserId } from '../lib/current-user'
import { problemMessage } from '../lib/problem'
import { useProfile } from '../lib/queries'
import { useSignedIn } from '../lib/session'

export const Route = createFileRoute('/users/$userId')({ component: Profile })

const PAGE_SIZE = 20

function Profile() {
  const { userId } = Route.useParams()
  const signedIn = useSignedIn()
  const me = useCurrentUserId()
  const profile = useProfile(userId)

  if (profile.isPending) return <p role="status">Loading…</p>
  if (profile.isError) {
    return (
      <p role="alert" className="text-danger">
        {problemMessage(profile.error)}
      </p>
    )
  }
  const data = profile.data
  return (
    <>
      <div className="flex items-center gap-4">
        <Avatar name={data.display_name} className="size-20 text-3xl" />
        <div className="min-w-0">
          <h1 className="text-3xl font-bold">{data.display_name}</h1>
          <p className="mt-1 text-sm text-muted-foreground" data-testid="profile-counts">
            {data.followers} {data.followers === 1 ? 'follower' : 'followers'} · following{' '}
            {data.following}
          </p>
        </div>
      </div>
      <div className="mt-3">
        {signedIn && me !== userId ? (
          <FollowButton userId={userId} />
        ) : !signedIn ? (
          <p className="text-sm">
            <Link to="/login" className="text-primary underline underline-offset-4">
              Sign in
            </Link>{' '}
            to follow.
          </p>
        ) : null}
      </div>
      <Uploads userId={userId} />
      <Playlists userId={userId} />
    </>
  )
}

function Uploads({ userId }: { userId: string }) {
  const uploads = useInfiniteQuery({
    queryKey: ['user-tracks', userId],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await listUserTracks({
          path: { user_id: userId },
          query: { limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) },
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
  })
  const tracks = uploads.data?.pages.flatMap((page) => page.items) ?? []
  return (
    <section aria-labelledby="uploads-heading" className="mt-8">
      <h2 id="uploads-heading" className="text-xl font-semibold">
        Uploads
      </h2>
      {uploads.isPending ? (
        <p className="mt-2" role="status">
          Loading…
        </p>
      ) : uploads.isError ? (
        <p className="mt-2 text-danger" role="alert">
          {problemMessage(uploads.error)}
        </p>
      ) : tracks.length === 0 ? (
        <p className="mt-2">No uploads yet.</p>
      ) : (
        <div className="mt-2">
          <TrackList tracks={tracks} label="Uploads" source="track" />
        </div>
      )}
      {uploads.hasNextPage && (
        <Button
          variant="outline"
          className="mt-4"
          disabled={uploads.isFetchingNextPage}
          onClick={() => {
            void uploads.fetchNextPage()
          }}
        >
          Show more
        </Button>
      )}
    </section>
  )
}

function Playlists({ userId }: { userId: string }) {
  const playlists = useQuery({
    queryKey: ['user-playlists', userId],
    queryFn: async () =>
      (
        await listUserPlaylists({
          path: { user_id: userId },
          query: { limit: 50 },
          throwOnError: true,
        })
      ).data.items,
  })
  return (
    <section aria-labelledby="playlists-heading" className="mt-8">
      <h2 id="playlists-heading" className="text-xl font-semibold">
        Playlists
      </h2>
      {playlists.isPending ? (
        <p className="mt-2" role="status">
          Loading…
        </p>
      ) : playlists.isError ? (
        <p className="mt-2 text-danger" role="alert">
          {problemMessage(playlists.error)}
        </p>
      ) : playlists.data.length === 0 ? (
        <p className="mt-2">No public playlists.</p>
      ) : (
        <div className="mt-3">
          <PlaylistGrid playlists={playlists.data} label="Playlists" />
        </div>
      )}
    </section>
  )
}
