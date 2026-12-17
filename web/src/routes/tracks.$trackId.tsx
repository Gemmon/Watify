import { formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { useQuery } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useState } from 'react'
import { getTrack, listSimilarTracks, type Track } from '../api/generated'
import { Comments } from '../components/Comments'
import { Cover } from '../components/Cover'
import { Fact, Hero, Owner } from '../components/Hero'
import { AnalysisNote } from '../components/analysis-note'
import { AddToPlaylistButton, FollowButton, LikeButton } from '../components/TrackActions'
import { TrackCounts } from '../components/TrackCounts'
import { TrackList } from '../components/TrackList'
import { IconButton } from '../components/ui/icon-button'
import { useCurrentUserId } from '../lib/current-user'
import { problemMessage } from '../lib/problem'
import { useSignedIn } from '../lib/session'
import { toQueueTrack } from '../lib/tracks'
import { playQueue, togglePlay } from '../player/controller'
import { formatTime } from '../player/format'
import { currentTrack, shownMs, usePlayer } from '../player/store'
import { Waveform } from '../player/Waveform'
import { BlockButton } from '../safety/BlockDialog'
import { ReportButton } from '../safety/ReportDialog'
import { isAnalysing, POLL_GIVE_UP_MS, pollDelayMs } from '../upload/poll'
import { TrackEditButton } from '../upload/TrackEditButton'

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
      if (!data || !isAnalysing(data)) return false
      if (Date.now() - startedAt > POLL_GIVE_UP_MS) return false
      return pollDelayMs(query.state.dataUpdateCount)
    },
  })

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
              </Fact>
            )}
            {data.duration_ms !== null && (
              <Fact name={t('track.factsLength')}>{formatTime(data.duration_ms)}</Fact>
            )}
          </>
        }
      >
        <TrackCounts stats={data.stats} />
        {playable && <Playback track={data} />}
        {playable && data.analysis_status !== 'done' && (
          <AnalysisNote status={data.analysis_status} analysing={isAnalysing(data)} />
        )}
        {data.description && <p className="break-words whitespace-pre-line">{data.description}</p>}
        <TrackEditButton key={data.id} track={data} />
        <Actions
          trackId={data.id}
          ownerId={data.owner_id}
          likes={data.stats.likes}
          published={data.status === 'published'}
        />
      </Hero>
      {data.status === 'published' && <MoreLikeThis trackId={data.id} />}
      <Comments trackId={data.id} ownerId={data.owner_id} />
    </>
  )
}

/** Play or pause next to the waveform, which seeks only while this track is in the player. */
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

/** Like, follow the uploader and add to a playlist; report and block on other people's tracks. */
function Actions({
  trackId,
  ownerId,
  published,
  likes,
}: {
  trackId: string
  ownerId: string
  published: boolean
  likes: number
}) {
  const { t } = useTranslation()
  const signedIn = useSignedIn()
  const me = useCurrentUserId()
  if (!signedIn) {
    if (!published) return null
    return (
      <p className="text-sm">
        <Link to="/login" className="text-primary underline underline-offset-4">
          {t('common.signIn')}
        </Link>{' '}
        {t('tracks.toLikeFollowAndAddToPlaylists')}
      </p>
    )
  }
  const others = me !== null && me !== ownerId
  if (!published && !others) return null
  return (
    <section aria-label={t('tracks.actions')} className="flex flex-wrap items-start gap-2">
      {published && (
        <>
          <LikeButton trackId={trackId} likes={likes} />
          {others && <FollowButton userId={ownerId} />}
          <AddToPlaylistButton trackId={trackId} />
        </>
      )}
      {others && (
        <div className="ml-auto flex gap-2">
          <ReportButton targetType="track" targetId={trackId} />
          <BlockButton userId={ownerId} displayName="the uploader" />
        </div>
      )}
    </section>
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
