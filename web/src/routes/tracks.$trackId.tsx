import { formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useQuery } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useEffect, useState } from 'react'
import { getTrack, listSimilarTracks, type Track } from '../api/generated'
import { Comments } from '../components/Comments'
import { Cover } from '../components/Cover'
import { Fact, Hero, Owner } from '../components/Hero'
import { AnalysisNote } from '../components/analysis-note'
import { AddToPlaylistButton, LikeButton } from '../components/TrackActions'
import { TrackCounts } from '../components/TrackCounts'
import { TrackList } from '../components/TrackList'
import { IconButton } from '../components/ui/icon-button'
import { Menu, type MenuItem } from '../components/ui/menu'
import { useCurrentUserId } from '../lib/current-user'
import { useFollowToggle } from '../lib/follow'
import { problemMessage } from '../lib/problem'
import { useSignedIn } from '../lib/session'
import { toQueueTrack } from '../lib/tracks'
import { playQueue, refreshCover, togglePlay } from '../player/controller'
import { formatTime } from '../player/format'
import { bpmAtSpeed, formatSpeed, usePlaybackSpeed } from '../player/speed'
import { currentTrack, shownMs, usePlayer } from '../player/store'
import { Waveform } from '../player/Waveform'
import { BlockDialog } from '../safety/BlockDialog'
import { ReportDialog } from '../safety/ReportDialog'
import { isAnalysing, POLL_GIVE_UP_MS, pollDelayMs } from '../upload/poll'
import { useCanEditTrack } from '../upload/can-edit'
import { TrackEditDialog } from '../upload/TrackEditButton'
import { canDelete } from '../upload/track-manage'
import { DeleteTrackDialog } from '../upload/TrackManage'

export const Route = createFileRoute('/tracks/$trackId')({ component: TrackPage })

function TrackPage() {
  const { t } = useTranslation()
  const { trackId } = Route.useParams()
  const [startedAt] = useState(() => Date.now())
  const track = useQuery({
    queryKey: ['track', trackId],
    queryFn: async () => (await getTrack({ path: { track_id: trackId }, throwOnError: true })).data,
    // The analysis is its own job after the track is ready (D-051): check again, backing
    // off, until its results arrive or it fails.
    refetchInterval: (query) => {
      const data = query.state.data
      // A new cover is resized in the background (D-088): look again until it is in.
      if (data?.cover_processing) return 2000
      if (!data || !isAnalysing(data)) return false
      if (Date.now() - startedAt > POLL_GIVE_UP_MS) return false
      return pollDelayMs(query.state.dataUpdateCount)
    },
  })
  // The player keeps its own copy of a queued track: give it a cover that changed here (#122).
  const shown = track.data
  useEffect(() => {
    if (shown) refreshCover(toQueueTrack(shown))
  }, [shown])

  if (track.isPending) return <p role="status">{t('common.loading')}</p>
  if (track.isError) {
    return (
      <p role="alert" className="text-danger">
        {problemMessage(track.error)}
      </p>
    )
  }
  const data = track.data
  const playable = data.status === 'published' || data.status === 'ready'
  return (
    <>
      <Hero
        title={data.title}
        byline={<Owner userId={data.owner_id} />}
        cover={
          <Cover
            trackId={data.id}
            url={data.media?.cover_512_url}
            className="size-40 shrink-0 rounded-2xl shadow-xl sm:size-52"
          />
        }
        backdrop={<Cover trackId={data.id} url={data.media?.cover_256_url} className="size-full" />}
        menu={<TrackMenu key={data.id} track={data} />}
        facts={
          <>
            {data.effective.genre && (
              <Fact name={t('track.factsGenre')} testId="track-genre">
                {data.effective.genre}
                {data.effective.style ? ` / ${data.effective.style}` : ''}
              </Fact>
            )}
            {data.effective.bpm != null && (
              <Fact name={t('track.factsBpm')} testId="track-bpm">
                {formatNumber(data.effective.bpm, { maximumFractionDigits: 1 })}
                <BpmAtSpeed bpm={data.effective.bpm} />
              </Fact>
            )}
            {data.duration_ms !== null && (
              <Fact name={t('track.factsLength')}>{formatTime(data.duration_ms)}</Fact>
            )}
          </>
        }
      >
        <div className="flex flex-wrap items-start justify-between gap-3">
          <TrackCounts stats={data.stats} />
          <QuickActions
            trackId={data.id}
            likes={data.stats.likes}
            published={data.status === 'published'}
          />
        </div>
        {playable && <Playback track={data} />}
        {playable && data.analysis_status !== 'done' && (
          <AnalysisNote status={data.analysis_status} analysing={isAnalysing(data)} />
        )}
        {data.description && <p className="break-words whitespace-pre-line">{data.description}</p>}
        <SignInPrompt published={data.status === 'published'} />
      </Hero>
      {data.status === 'published' && <MoreLikeThis trackId={data.id} />}
      <Comments trackId={data.id} ownerId={data.owner_id} />
    </>
  )
}

/** Play or pause next to the waveform, which seeks only while this track is in the player. */
/** At another speed than 1× (D-085), the tempo it plays at, after the recorded one. */
function BpmAtSpeed({ bpm }: { bpm: number }) {
  const { t } = useTranslation()
  const speed = usePlaybackSpeed((state) => state.speed)
  if (speed === 1) return null
  return (
    <span className="text-muted-foreground" data-testid="track-bpm-at-speed">
      {' · '}
      {t('tracks.bpmAtSpeed', {
        bpm: formatNumber(bpmAtSpeed(bpm, speed), { maximumFractionDigits: 1 }),
        speed: formatSpeed(speed),
      })}
    </span>
  )
}

function Playback({ track }: { track: Track }) {
  const { t } = useTranslation()
  const state = usePlayer()
  const current = currentTrack(state)?.id === track.id
  const playing = current && state.playing
  return (
    <div className="flex items-center gap-4">
      <IconButton
        variant="primary"
        icon={playing ? 'pause' : 'play'}
        label={playing ? t('common.pause') : t('common.play')}
        className="size-14"
        iconClassName="size-7"
        onClick={() => {
          if (current) togglePlay()
          else playQueue([toQueueTrack(track)], 0, 'track')
        }}
      />
      {track.duration_ms ? (
        <div className="min-w-0 flex-1">
          <Waveform
            trackId={track.id}
            durationMs={track.duration_ms}
            currentMs={current ? shownMs(state) : 0}
            playing={playing && state.scrubMs === null}
            disabled={!current}
          />
        </div>
      ) : null}
    </div>
  )
}

/** Like and add to a playlist: the two actions kept next to the counts. */
function QuickActions({
  trackId,
  likes,
  published,
}: {
  trackId: string
  likes: number
  published: boolean
}) {
  const { t } = useTranslation()
  const signedIn = useSignedIn()
  if (!signedIn || !published) return null
  return (
    <section aria-label={t('tracks.actions')} className="flex items-start gap-2">
      <LikeButton trackId={trackId} likes={likes} />
      <AddToPlaylistButton trackId={trackId} />
    </section>
  )
}

function SignInPrompt({ published }: { published: boolean }) {
  const { t } = useTranslation()
  const signedIn = useSignedIn()
  if (signedIn || !published) return null
  return (
    <p className="text-sm">
      <Link to="/login" className="text-primary underline underline-offset-4">
        {t('common.signIn')}
      </Link>{' '}
      {t('tracks.toLikeFollowAndAddToPlaylists')}
    </p>
  )
}

type TrackDialog = 'edit' | 'delete' | 'report' | 'block'

/**
 * The "⋮" menu in the corner of the track: editing and deleting for its owner (D-088);
 * following, reporting and blocking the uploader for everyone else who is signed in.
 */
function TrackMenu({ track }: { track: Track }) {
  const { t } = useTranslation()
  const signedIn = useSignedIn()
  const me = useCurrentUserId()
  const canEdit = useCanEditTrack(track)
  const [dialog, setDialog] = useState<TrackDialog | null>(null)
  const close = () => {
    setDialog(null)
  }
  const others = signedIn && me !== null && me !== track.owner_id
  const ownerItems: MenuItem[] = []
  if (canEdit) {
    ownerItems.push({
      label: t('tracks.editDetails'),
      icon: 'edit',
      onSelect: () => {
        setDialog('edit')
      },
    })
  }
  if (me === track.owner_id && canDelete(track.status)) {
    ownerItems.push({
      label: t('tracks.deleteTrack'),
      icon: 'remove',
      destructive: true,
      onSelect: () => {
        setDialog('delete')
      },
    })
  }
  return (
    <>
      {others ? (
        <OthersMenu
          ownerId={track.owner_id}
          published={track.status === 'published'}
          onOpen={setDialog}
        />
      ) : (
        ownerItems.length > 0 && <Menu label={t('tracks.trackOptions')} items={ownerItems} />
      )}
      {dialog === 'edit' && <TrackEditDialog track={track} onClose={close} />}
      {dialog === 'delete' && <DeleteTrackDialog track={track} onClose={close} />}
      {dialog === 'report' && (
        <ReportDialog targetType="track" targetId={track.id} onClose={close} />
      )}
      {dialog === 'block' && (
        <BlockDialog
          userId={track.owner_id}
          displayName={t('blockDialog.theUploader')}
          onClose={close}
        />
      )}
    </>
  )
}

function OthersMenu({
  ownerId,
  published,
  onOpen,
}: {
  ownerId: string
  published: boolean
  onOpen: (dialog: TrackDialog) => void
}) {
  const { t } = useTranslation()
  const { profile, following, toggle } = useFollowToggle(ownerId)
  const name = profile.data?.display_name
  const followLabel = name
    ? t(following ? 'tracks.unfollowName' : 'tracks.followName', { name })
    : t(following ? 'tracks.unfollowUploader' : 'tracks.followUploader')
  const items: MenuItem[] = [
    ...(published
      ? [
          {
            label: followLabel,
            icon: following ? ('following' as const) : ('follow' as const),
            disabled: profile.isPending || toggle.isPending,
            onSelect: () => {
              toggle.mutate()
            },
          },
        ]
      : []),
    {
      label: t('tracks.reportTrack'),
      icon: 'report',
      onSelect: () => {
        onOpen('report')
      },
    },
    {
      label: t('tracks.blockTheUploader'),
      icon: 'block',
      destructive: true,
      onSelect: () => {
        onOpen('block')
      },
    },
  ]
  return (
    <div className="flex flex-col items-end gap-1">
      <Menu label={t('tracks.trackOptions')} items={items} />
      {toggle.isError && (
        <p role="alert" className="max-w-64 text-right text-sm text-danger">
          {problemMessage(toggle.error)}
        </p>
      )}
    </div>
  )
}

function MoreLikeThis({ trackId }: { trackId: string }) {
  const { t } = useTranslation()
  const similar = useQuery({
    queryKey: ['similar', trackId],
    queryFn: async () =>
      (await listSimilarTracks({ path: { track_id: trackId }, throwOnError: true })).data.items,
    // Impressions are logged when it is served (D-058): once per visit, not per focus.
    staleTime: 5 * 60_000,
    refetchOnWindowFocus: false,
  })
  const tracks = similar.data?.map((item) => item.track) ?? []
  return (
    <section aria-labelledby="similar-heading" className="mt-10">
      <h2 id="similar-heading" className="text-xl font-semibold">
        {t('tracks.moreLikeThis')}
      </h2>
      {similar.isPending ? (
        <p className="mt-2" role="status">
          {t('common.loading')}
        </p>
      ) : similar.isError ? (
        <p className="mt-2 text-danger" role="alert">
          {problemMessage(similar.error)}
        </p>
      ) : tracks.length === 0 ? (
        <p className="mt-2 text-muted-foreground">{t('tracks.noSimilarTracksYet')}</p>
      ) : (
        <div className="mt-2">
          <TrackList
            tracks={tracks}
            label={t('tracks.moreLikeThis')}
            source="recs:more_like_this"
          />
        </div>
      )}
    </section>
  )
}
