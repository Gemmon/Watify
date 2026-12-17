import { formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { getPlaylist, listPlaylistTracks, removePlaylistTrack } from '../api/generated'
import { Cover } from '../components/Cover'
import { EmptyState } from '../components/EmptyState'
import { Fact, Hero, Owner } from '../components/Hero'
import { PlayAllButton } from '../components/PlayAllButton'
import { PlaylistCover } from '../components/PlaylistCover'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { IconButton } from '../components/ui/icon-button'
import { useCurrentUserId } from '../lib/current-user'
import { problemMessage } from '../lib/problem'
import { BlockButton } from '../safety/BlockDialog'
import { ReportButton } from '../safety/ReportDialog'

export const Route = createFileRoute('/playlists/$playlistId')({ component: PlaylistPage })

const PAGE_SIZE = 50

function PlaylistPage() {
  const { t } = useTranslation()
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

  if (playlist.isPending) return <p role="status">{t('common.loading')}</p>
  if (playlist.isError) {
    return (
      <p role="alert" className="text-danger">
        {problemMessage(playlist.error)}
      </p>
    )
  }
  const data = playlist.data
  const owned = me === data.owner_id
  const items = entries.data?.pages.flatMap((page) => page.items) ?? []
  const tracks = items.map((entry) => entry.track)

  /** Every page, or what could be loaded when one fails. */
  async function loadAll() {
    let result = entries
    while (result.hasNextPage) {
      const next = await result.fetchNextPage()
      if (next.isError) break
      result = next
    }
    return result.data?.pages.flatMap((page) => page.items.map((entry) => entry.track)) ?? []
  }

  return (
    <>
      <Hero
        title={data.title}
        byline={<Owner userId={data.owner_id} />}
        cover={
          <PlaylistCover playlistId={data.id} className="w-40 shrink-0 drop-shadow-xl sm:w-52" />
        }
        backdrop={<Cover trackId={data.id} url={null} className="size-full" />}
        facts={
          <>
            <Fact name={t('playlists.factsTracks')}>{formatNumber(data.track_count)}</Fact>
            {data.visibility === 'private' && (
              <Fact name={t('playlists.factsVisibility')}>{t('common.private')}</Fact>
            )}
          </>
        }
      >
        {data.removed && (
          <p className="text-danger">{t('playlists.aModeratorRemovedThisPlaylist')}</p>
        )}
        <div className="flex items-center gap-2">
          <PlayAllButton tracks={tracks} source="playlist" loadAll={loadAll} />
          {me !== null && !owned && (
            <div className="ml-auto flex gap-2">
              <ReportButton targetType="playlist" targetId={data.id} />
              <BlockButton userId={data.owner_id} displayName="the owner" />
            </div>
          )}
        </div>
      </Hero>
      {entries.isPending ? (
        <p className="mt-4" role="status">
          {t('common.loading')}
        </p>
      ) : entries.isError ? (
        <p className="mt-4 text-danger" role="alert">
          {problemMessage(entries.error)}
        </p>
      ) : items.length === 0 ? (
        <div className="mt-6">
          <EmptyState icon="playlistAdd" text={t('playlists.empty')}>
            {owned && (
              <Button asChild variant="outline">
                <Link to="/browse">{t('playlists.browseMusic')}</Link>
              </Button>
            )}
          </EmptyState>
        </div>
      ) : (
        <div className="mt-6">
          <TrackList
            tracks={tracks}
            label={t('playlists.playlistTracks')}
            source="playlist"
            actions={
              owned
                ? (track, index) => (
                    <IconButton
                      variant="ghost"
                      icon="close"
                      label={t('playlists.removeFromThePlaylist', { value: track.title })}
                      disabled={remove.isPending}
                      onClick={() => {
                        const entry = items[index]
                        if (entry) remove.mutate(entry.position)
                      }}
                    />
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
          {t('common.showMore')}
        </Button>
      )}
    </>
  )
}
