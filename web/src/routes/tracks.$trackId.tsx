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
import { bpmAtSpeed, formatSpeed, usePlaybackSpeed } from '../player/speed'
import { currentTrack, shownMs, usePlayer } from '../player/store'
import { Waveform } from '../player/Waveform'
import { BlockButton } from '../safety/BlockDialog'
import { ReportButton } from '../safety/ReportDialog'
import { formatBpm } from '../upload/bpm'
import { isAnalysing, POLL_GIVE_UP_MS, pollDelayMs } from '../upload/poll'
import { TrackEditButton } from '../upload/TrackEditButton'

export const Route = createFileRoute('/tracks/$trackId')({ component: TrackPage })

function TrackPage() {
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

  if (track.isPending) return <p role="status">Loading…</p>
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
              <Fact name="Genre" testId="track-genre">
                {data.effective.genre}
                {data.effective.style ? ` / ${data.effective.style}` : ''}
              </Fact>
            )}
            {data.effective.bpm != null && (
              <Fact name="BPM" testId="track-bpm">
                {formatBpm(data.effective.bpm)}
                <BpmAtSpeed bpm={data.effective.bpm} />
              </Fact>
            )}
            {data.duration_ms !== null && <Fact name="Length">{formatTime(data.duration_ms)}</Fact>}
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
/** At another speed than 1× (D-085), the tempo it plays at, after the recorded one. */
function BpmAtSpeed({ bpm }: { bpm: number }) {
  const speed = usePlaybackSpeed((state) => state.speed)
  if (speed === 1) return null
  return (
    <span className="text-muted-foreground" data-testid="track-bpm-at-speed">
      {` · ${formatBpm(bpmAtSpeed(bpm, speed))} at ${formatSpeed(speed)}`}
    </span>
  )
}

function Playback({ track }: { track: Track }) {
  const state = usePlayer()
  const current = currentTrack(state)?.id === track.id
  const playing = current && state.playing
  return (
    <div className="flex items-center gap-4">
      <IconButton
        variant="primary"
        icon={playing ? 'pause' : 'play'}
        label={playing ? 'Pause' : 'Play'}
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
  const signedIn = useSignedIn()
  const me = useCurrentUserId()
  if (!signedIn) {
    if (!published) return null
    return (
      <p className="text-sm">
        <Link to="/login" className="text-primary underline underline-offset-4">
          Sign in
        </Link>{' '}
        to like, follow and add to playlists.
      </p>
    )
  }
  const others = me !== null && me !== ownerId
  if (!published && !others) return null
  return (
    <section aria-label="Actions" className="flex flex-wrap items-start gap-2">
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
        More like this
      </h2>
      {similar.isPending ? (
        <p className="mt-2" role="status">
          Loading…
        </p>
      ) : similar.isError ? (
        <p className="mt-2 text-danger" role="alert">
          {problemMessage(similar.error)}
        </p>
      ) : tracks.length === 0 ? (
        <p className="mt-2 text-muted-foreground">No similar tracks yet.</p>
      ) : (
        <div className="mt-2">
          <TrackList tracks={tracks} label="More like this" source="recs:more_like_this" />
        </div>
      )}
    </section>
  )
}
