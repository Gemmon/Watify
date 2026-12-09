import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { getPlaylist, listPlaylistTracks, removePlaylistTrack } from '../api/generated'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { useCurrentUserId } from '../lib/current-user'
import { problemMessage } from '../lib/problem'

export const Route = createFileRoute('/playlists/$playlistId')({ component: PlaylistPage })

const PAGE_SIZE = 50

function PlaylistPage() {
  const { playlistId } = Route.useParams()
  const queryClient = useQueryClient()
  const me = useCurrentUserId()
  const playlist = useQuery({
    queryKey: ['playlist', playlistId, 'info'],
    queryFn: async () =>
      (await getPlaylist({ path: { playlist_id: playlistId }, throwOnError: true })).data,
  })
  const entries = useInfiniteQuery({
    queryKey: ['playlist', playlistId, 'tracks'],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await listPlaylistTracks({
          path: { playlist_id: playlistId },
          query: { limit: PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) },
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
  })
  const remove = useMutation({
    mutationFn: async (position: number) =>
      removePlaylistTrack({
        path: { playlist_id: playlistId, position },
        throwOnError: true,
      }),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['playlist', playlistId] })
      await queryClient.invalidateQueries({ queryKey: ['me', 'playlists'] })
    },
  })

  if (playlist.isPending) return <p role="status">Loading…</p>
  if (playlist.isError) {
    return (
      <p role="alert" className="text-danger">
        {problemMessage(playlist.error)}
      </p>
    )
  }
  const owned = me === playlist.data.owner_id
  const items = entries.data?.pages.flatMap((page) => page.items) ?? []
  return (
    <>
      <h1 className="text-2xl font-semibold">{playlist.data.title}</h1>
      <p className="mt-1 text-sm">
        <Link
          to="/users/$userId"
          params={{ userId: playlist.data.owner_id }}
          className="text-primary underline underline-offset-4"
        >
          Playlist owner
        </Link>
      </p>
      {entries.isPending ? (
        <p className="mt-4" role="status">
          Loading…
        </p>
      ) : entries.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(entries.error)}
        </p>
      ) : items.length === 0 ? (
        <p className="mt-4">This playlist is empty.</p>
      ) : (
        <div className="mt-4">
          <TrackList
            tracks={items.map((entry) => entry.track)}
            label="Playlist tracks"
            source="playlist"
            actions={
              owned
                ? (track, index) => (
                    <Button
                      variant="outline"
                      aria-label={`Remove ${track.title} from the playlist`}
                      disabled={remove.isPending}
                      onClick={() => {
                        const entry = items[index]
                        if (entry) remove.mutate(entry.position)
                      }}
                    >
                      Remove
                    </Button>
                  )
                : undefined
            }
          />
        </div>
      )}
      {remove.isError && (
        <p role="alert" className="mt-2 text-sm text-danger">
          {problemMessage(remove.error)}
        </p>
      )}
      {entries.hasNextPage && (
        <Button
          variant="outline"
          className="mt-4"
          disabled={entries.isFetchingNextPage}
          onClick={() => {
            void entries.fetchNextPage()
          }}
        >
          Show more
        </Button>
      )}
    </>
  )
}
