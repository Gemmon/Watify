import { formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useRef, useState } from 'react'
import {
  getPlaylist,
  listPlaylistTracks,
  removePlaylistTrack,
  reorderPlaylist,
} from '../api/generated'
import { EmptyState } from '../components/EmptyState'
import { Fact, Hero, Owner } from '../components/Hero'
import { PlayAllButton } from '../components/PlayAllButton'
import { PlaylistCover } from '../components/PlaylistCover'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { IconButton } from '../components/ui/icon-button'
import { useCurrentUserId } from '../lib/current-user'
import { AddTracksDialog } from '../playlists/AddTracks'
import { DeletePlaylistButton } from '../playlists/DeletePlaylist'
import { PlaylistBackdrop } from '../playlists/PlaylistBackdrop'
import { PlaylistSettingsButton } from '../playlists/PlaylistSettings'
import { moveEntry } from '../playlists/reorder'
import { ShareButton } from '../playlists/ShareButton'
import { visibilityLabel } from '../playlists/visibility'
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
  const [adding, setAdding] = useState(false)
  const addButton = useRef<HTMLButtonElement>(null)
  const playlist = useQuery({
    queryKey: ['playlist', playlistId, 'info'],
    queryFn: async () =>
      (await getPlaylist({ path: { playlist_id: playlistId }, throwOnError: true })).data,
  })
  const entriesKey = ['playlist', playlistId, 'tracks']
  const entries = useInfiniteQuery({
    queryKey: entriesKey,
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

  // Moves show at once and go back if the server refuses (D-087).
  const reorder = useMutation({
    mutationFn: async ({
      from,
      to,
    }: {
      from: number
      to: number
      fromIndex: number
      toIndex: number
    }) =>
      reorderPlaylist({
        path: { playlist_id: playlistId },
        body: { from, to },
        throwOnError: true,
      }),
    onMutate: async ({ fromIndex, toIndex }) => {
      await queryClient.cancelQueries({ queryKey: entriesKey })
      const before = queryClient.getQueryData<NonNullable<typeof entries.data>>(entriesKey)
      if (before) queryClient.setQueryData(entriesKey, moveEntry(before, fromIndex, toIndex))
      return { before }
    },
    onError: (_error, _move, context) => {
      if (context?.before) queryClient.setQueryData(entriesKey, context.before)
    },
    onSettled: async () => {
      // The cover shows the first tracks, here and in the side menu.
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
  const presentIds = new Set(tracks.map((track) => track.id))
  const canReorder = owned && !data.removed && !entries.hasNextPage

  function move(fromIndex: number, toIndex: number) {
    const from = items[fromIndex]
    const to = items[toIndex]
    if (!from || !to || reorder.isPending) return
    reorder.mutate({ from: from.position, to: to.position, fromIndex, toIndex })
  }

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
          <PlaylistCover
            playlistId={data.id}
            covers={data.covers}
            large
            className="w-40 shrink-0 drop-shadow-xl sm:w-52"
          />
        }
        backdrop={<PlaylistBackdrop playlistId={data.id} tracks={tracks} />}
        facts={
          <>
            <Fact name={t('playlists.factsTracks')}>{formatNumber(data.track_count)}</Fact>
            {data.visibility !== 'public' && (
              <Fact name={t('playlists.factsVisibility')}>{visibilityLabel(data.visibility)}</Fact>
            )}
          </>
        }
      >
        {data.removed && (
          <p className="text-danger">{t('playlists.aModeratorRemovedThisPlaylist')}</p>
        )}
        <div className="flex items-center gap-2">
          <PlayAllButton tracks={tracks} source="playlist" loadAll={loadAll} />
          {data.visibility !== 'private' && !data.removed && <ShareButton playlistId={data.id} />}
          {owned && !data.removed && (
            <IconButton
              ref={addButton}
              icon="plus"
              label={t('addTracks.addTracks')}
              aria-haspopup="dialog"
              onClick={() => {
                setAdding(true)
              }}
            />
          )}
          {owned && !data.removed && <PlaylistSettingsButton playlist={data} />}
          {owned && !data.removed && <DeletePlaylistButton playlist={data} />}
          {me !== null && !owned && (
            <div className="ml-auto flex gap-2">
              <ReportButton targetType="playlist" targetId={data.id} />
              <BlockButton userId={data.owner_id} displayName={t('blockDialog.theOwner')} />
            </div>
          )}
        </div>
      </Hero>
      {adding && owned && !data.removed && (
        <AddTracksDialog
          playlist={data}
          presentIds={presentIds}
          onClose={() => {
            setAdding(false)
          }}
        />
      )}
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
              <div className="flex flex-wrap justify-center gap-2">
                {!data.removed && (
                  <Button
                    type="button"
                    aria-haspopup="dialog"
                    onClick={() => {
                      // The dialog gives focus back on closing; this button may be gone by then.
                      addButton.current?.focus()
                      setAdding(true)
                    }}
                  >
                    {t('addTracks.addTracks')}
                  </Button>
                )}
                <Button asChild variant="outline">
                  <Link to="/browse">{t('playlists.browseMusic')}</Link>
                </Button>
              </div>
            )}
          </EmptyState>
        </div>
      ) : (
        <div className="mt-6">
          <TrackList
            tracks={tracks}
            label={t('playlists.playlistTracks')}
            source="playlist"
            onMove={canReorder ? move : undefined}
            actions={
              owned
                ? (track, index) => (
                    <div className="flex">
                      {canReorder && (
                        <>
                          <IconButton
                            variant="ghost"
                            icon="arrowUp"
                            label={t('playlists.moveUp', { value: track.title })}
                            disabled={index === 0 || reorder.isPending}
                            onClick={() => {
                              move(index, index - 1)
                            }}
                          />
                          <IconButton
                            variant="ghost"
                            icon="arrowDown"
                            label={t('playlists.moveDown', { value: track.title })}
                            disabled={index === items.length - 1 || reorder.isPending}
                            onClick={() => {
                              move(index, index + 1)
                            }}
                          />
                        </>
                      )}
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
                    </div>
                  )
                : undefined
            }
          />
        </div>
      )}
      {reorder.isError && (
        <p role="alert" className="mt-2 text-sm text-danger">
          {problemMessage(reorder.error)}
        </p>
      )}
      {owned && entries.hasNextPage && (
        <p className="mt-2 text-sm text-muted-foreground">{t('playlists.showWholeToReorder')}</p>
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
