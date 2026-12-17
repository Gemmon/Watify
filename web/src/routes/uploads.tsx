import { useTranslation } from 'react-i18next'
import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type InfiniteData,
  type QueryClient,
} from '@tanstack/react-query'
import { createFileRoute, Link, redirect } from '@tanstack/react-router'
import { useEffect, useState } from 'react'
import { getTrack, listMyTracks, publishTrack, type PageTrack, type Track } from '../api/generated'
import { EmptyState } from '../components/EmptyState'
import { FormError } from '../components/form'
import { TermsPrompt } from '../components/TermsPrompt'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { useCurrentUserId } from '../lib/current-user'
import { problemMessage } from '../lib/problem'
import { isSignedIn } from '../lib/session'
import { isTermsProblem } from '../lib/terms'
import { discardDraft, uploadError, useUpload } from '../upload/manager'
import {
  mergeUploads,
  myTracksKey,
  trackActions,
  uploadReason,
  uploadState,
  uploadsToPoll,
} from '../upload/my-uploads'
import { POLL_GIVE_UP_MS, pollDelayMs } from '../upload/poll'
import { TrackEditButton } from '../upload/TrackEditButton'

export const Route = createFileRoute('/uploads')({
  beforeLoad: () => {
    if (!isSignedIn()) redirect({ to: '/login', throw: true })
  },
  component: MyUploads,
})

function MyUploads() {
  const { t } = useTranslation()
  const owner = useCurrentUserId()
  const drafts = useUpload((view) => view.activeDrafts)
  const handoffs = useUpload((view) => view.handoffs)
  const [startedAt] = useState(() => Date.now())
  const [lastCheckedAt, setLastCheckedAt] = useState(startedAt)
  const queryClient = useQueryClient()
  const listKey = myTracksKey(owner)
  const uploads = useInfiniteQuery({
    queryKey: listKey,
    enabled: owner !== null,
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam, signal }) =>
      (
        await listMyTracks({
          query: pageParam ? { cursor: pageParam } : undefined,
          signal,
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.next_cursor ?? null,
    refetchOnWindowFocus: true,
  })
  const tracks = uploads.data?.pages.flatMap((page) => page.items) ?? []
  const pendingTracks = (items: Track[], now: number) =>
    uploadsToPoll(items, { owner, drafts, handoffs, startedAt, now })
  useQuery({
    queryKey: ['me', 'upload-status', owner],
    enabled: pendingTracks(tracks, lastCheckedAt).length > 0,
    queryFn: ({ signal }) =>
      refreshUploadStatuses(queryClient, listKey, signal, (items, checkedAt) => {
        setLastCheckedAt(checkedAt)
        return pendingTracks(items, checkedAt)
      }),
    refetchInterval: (query) => {
      if (pendingTracks(tracks, lastCheckedAt).length === 0) return false
      return Math.min(
        pollDelayMs(query.state.dataUpdateCount),
        startedAt + POLL_GIVE_UP_MS - lastCheckedAt,
      )
    },
  })
  const { active, unlisted } = mergeUploads(tracks, drafts, owner)
  const activeIds = [...active.keys()].sort().join(',')
  const handoffIds = handoffs
    .filter((item) => item.owner === owner)
    .map(({ id }) => id)
    .sort()
    .join(',')
  const action = useMutation({
    mutationFn: async ({
      id,
      operation,
      owner,
    }: {
      id: string
      operation: 'discard' | 'publish'
      owner: string
    }) => {
      if (operation === 'discard') {
        await discardDraft(id, owner)
      } else {
        const { data } = await publishTrack({ path: { track_id: id }, throwOnError: true })
        queryClient.setQueryData(['track', id], data)
      }
    },
    onSettled: async (_data, _error, variables) =>
      queryClient.invalidateQueries({ queryKey: myTracksKey(variables.owner) }),
  })
  useEffect(() => {
    // Refresh when the browser creates a draft or hands it off to the worker.
    void queryClient.invalidateQueries({ queryKey: myTracksKey(owner) })
  }, [activeIds, handoffIds, owner, queryClient])

  if (owner === null) return null
  const actions = (id: string, status: Track['status'], track?: Track) => {
    const { edit, discard, publish } = trackActions(status, active.has(id))
    if (!discard && !publish && !edit) return null

    return (
      <div className="flex flex-wrap justify-end gap-2">
        {track && <TrackEditButton track={track} />}
        {publish && (
          <Button
            className="px-3 py-1.5"
            disabled={action.isPending}
            onClick={() => {
              action.mutate({ id, operation: 'publish', owner })
            }}
          >
            {t('common.publish')}
          </Button>
        )}
        {discard && (
          <Button
            className="px-3 py-1.5"
            variant="outline"
            disabled={action.isPending}
            onClick={() => {
              action.mutate({ id, operation: 'discard', owner })
            }}
          >
            {t('uploads.discard')}
          </Button>
        )}
      </div>
    )
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-3xl font-bold">{t('uploads.myUploads')}</h1>
        <Button asChild variant="outline">
          <Link to="/upload">{t('uploads.uploadATrack')}</Link>
        </Button>
      </div>
      {uploads.isPending && <p role="status">{t('common.loading')}</p>}
      <FormError message={uploads.isError ? problemMessage(uploads.error) : null} />
      {isTermsProblem(action.error) ? (
        <TermsPrompt onAccepted={action.reset} />
      ) : (
        <FormError message={action.isError ? uploadError(action.error) : null} />
      )}
      {unlisted.length > 0 && (
        <ul
          aria-label={t('uploads.activeTransfers')}
          className="divide-y divide-border rounded-2xl border border-border bg-surface"
        >
          {unlisted.map((draft) => (
            <li key={draft.id} className="flex items-center justify-between gap-3 px-4 py-3">
              <div className="min-w-0">
                <Link to="/upload" className="block truncate font-semibold text-primary">
                  {draft.title}
                </Link>
                <p className="text-sm text-muted-foreground">
                  {uploadState({ status: 'draft' }, draft)}
                </p>
              </div>
              {actions(draft.id, 'draft')}
            </li>
          ))}
        </ul>
      )}
      {tracks.length > 0 && (
        <TrackList
          tracks={tracks}
          label={t('uploads.uploadedTracks')}
          source="track"
          rowKey={(track) => track.id}
          canPlay={(track) => trackActions(track.status, false).play}
          details={(track) => (
            <div className="text-sm break-words text-muted-foreground">
              <p>{uploadState(track, active.get(track.id))}</p>
              {uploadReason(track)}
            </div>
          )}
          actions={(track) => actions(track.id, track.status, track)}
        />
      )}
      {uploads.isSuccess && tracks.length === 0 && unlisted.length === 0 && (
        <EmptyState icon="upload" text={t('uploads.empty')} />
      )}
      {uploads.hasNextPage && (
        <Button
          variant="outline"
          disabled={uploads.isFetchingNextPage}
          onClick={() => void uploads.fetchNextPage()}
        >
          {uploads.isFetchingNextPage ? t('common.loading') : t('uploads.loadMore')}
        </Button>
      )}
    </div>
  )
}

async function refreshUploadStatuses(
  queryClient: QueryClient,
  listKey: ReturnType<typeof myTracksKey>,
  signal: AbortSignal,
  selectTracks: (items: Track[], checkedAt: number) => Track[],
) {
  const cached = queryClient.getQueryData<InfiniteData<PageTrack>>(listKey)
  const pending = selectTracks(cached?.pages.flatMap((page) => page.items) ?? [], Date.now())
  const results = await Promise.allSettled(
    pending.map(async (track) => {
      const { data } = await getTrack({
        path: { track_id: track.id },
        signal,
        throwOnError: true,
      })
      return [track, data] as const
    }),
  )
  // Match the cached snapshot so a concurrent list refresh or edit keeps its newer data.
  const updates = new Map(
    results.flatMap((result) => (result.status === 'fulfilled' ? [result.value] : [])),
  )
  if (!signal.aborted && updates.size > 0) {
    queryClient.setQueryData<InfiniteData<PageTrack>>(
      listKey,
      (current) =>
        current && {
          ...current,
          pages: current.pages.map((page) => ({
            ...page,
            items: page.items.map((track) => updates.get(track) ?? track),
          })),
        },
    )
  }
  return null
}
