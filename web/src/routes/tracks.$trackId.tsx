import { useQuery } from '@tanstack/react-query'
import { createFileRoute, Link } from '@tanstack/react-router'
import { useState } from 'react'
import { getTrack, listSimilarTracks } from '../api/generated'
import { Comments } from '../components/Comments'
import { Cover } from '../components/Cover'
import { AnalysisNote } from '../components/analysis-note'
import { AddToPlaylist, FollowButton, LikeButton } from '../components/TrackActions'
import { TrackList } from '../components/TrackList'
import { Button } from '../components/ui/button'
import { useCurrentUserId } from '../lib/current-user'
import { problemMessage } from '../lib/problem'
import { useProfile } from '../lib/queries'
import { useSignedIn } from '../lib/session'
import { playQueue } from '../player/controller'
import { formatTime } from '../player/format'
import { currentTrack, usePlayer } from '../player/store'
import { Waveform } from '../player/Waveform'
import { BlockButton } from '../safety/BlockDialog'
import { ReportButton } from '../safety/ReportDialog'
import { formatBpm } from '../upload/bpm'
import { isAnalysing, POLL_GIVE_UP_MS, pollDelayMs } from '../upload/poll'

export const Route = createFileRoute('/tracks/$trackId')({ component: TrackPage })

function TrackPage() {
  const { trackId } = Route.useParams()
  const me = useCurrentUserId()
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
      <div className="flex flex-col gap-4 sm:flex-row sm:items-end sm:gap-6">
        <Cover
          trackId={data.id}
          url={data.media?.cover_512_url}
          className="size-40 shrink-0 rounded-2xl sm:size-48"
        />
        <div className="min-w-0">
          <h1 className="text-3xl font-bold break-words">{data.title}</h1>
          <Uploader userId={data.owner_id} />
        </div>
      </div>
      <dl className="mt-4 grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
        {data.duration_ms !== null && (
          <>
            <dt className="text-muted-foreground">Length</dt>
            <dd>{formatTime(data.duration_ms)}</dd>
          </>
        )}
        {data.effective.genre && (
          <>
            <dt className="text-muted-foreground">Genre</dt>
            <dd data-testid="track-genre">
              {data.effective.genre}
              {data.effective.style ? ` / ${data.effective.style}` : ''}
            </dd>
          </>
        )}
        {data.effective.bpm != null && (
          <>
            <dt className="text-muted-foreground">BPM</dt>
            <dd data-testid="track-bpm">{formatBpm(data.effective.bpm)}</dd>
          </>
        )}
      </dl>
      {playable && data.analysis_status !== 'done' && (
        <div className="mt-2">
          <AnalysisNote status={data.analysis_status} analysing={isAnalysing(data)} />
        </div>
      )}
      {data.description && <p className="mt-4 whitespace-pre-line">{data.description}</p>}
      {playable && (
        <Button
          className="mt-6"
          onClick={() => {
            playQueue(
              [{ id: data.id, title: data.title, coverUrl: data.media?.cover_512_url ?? null }],
              0,
              'track',
            )
          }}
        >
          Play
        </Button>
      )}
      {playable && <TrackWaveform trackId={data.id} durationMs={data.duration_ms} />}
      {data.status === 'published' && <Actions trackId={data.id} ownerId={data.owner_id} />}
      {me !== null && me !== data.owner_id && (
        <div className="mt-4 flex flex-wrap gap-x-4 text-sm">
          <ReportButton targetType="track" targetId={data.id} />
          <BlockButton userId={data.owner_id} displayName="the uploader" />
        </div>
      )}
      {data.status === 'published' && <MoreLikeThis trackId={data.id} />}
      <Comments trackId={data.id} ownerId={data.owner_id} />
    </>
  )
}

function Uploader({ userId }: { userId: string }) {
  const profile = useProfile(userId)
  if (!profile.data) return null
  return (
    <p className="mt-1 text-sm">
      By{' '}
      <Link
        to="/users/$userId"
        params={{ userId }}
        className="text-primary underline underline-offset-4"
      >
        {profile.data.display_name}
      </Link>
    </p>
  )
}

/** The waveform of the track; it shows the playhead while this track is the one playing. */
function TrackWaveform({ trackId, durationMs }: { trackId: string; durationMs: number | null }) {
  const state = usePlayer()
  const playing = currentTrack(state)?.id === trackId
  if (!durationMs) return null
  return (
    <div className="mt-4">
      <Waveform
        trackId={trackId}
        durationMs={durationMs}
        currentMs={playing ? state.currentMs : 0}
        playing={playing && state.playing}
      />
    </div>
  )
}

/** Like, add to a playlist and follow the uploader (signed in; not on your own track for follow). */
function Actions({ trackId, ownerId }: { trackId: string; ownerId: string }) {
  const signedIn = useSignedIn()
  const me = useCurrentUserId()
  if (!signedIn) {
    return (
      <p className="mt-6 text-sm">
        <Link to="/login" className="text-primary underline underline-offset-4">
          Sign in
        </Link>{' '}
        to like, follow and add to playlists.
      </p>
    )
  }
  return (
    <section aria-label="Actions" className="mt-6 space-y-4">
      <div className="flex flex-wrap items-start gap-3">
        <LikeButton trackId={trackId} />
        {me !== ownerId && <FollowButton userId={ownerId} />}
      </div>
      <AddToPlaylist trackId={trackId} />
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
