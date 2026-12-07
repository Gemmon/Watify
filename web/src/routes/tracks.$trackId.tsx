import { useQuery } from '@tanstack/react-query'
import { createFileRoute } from '@tanstack/react-router'
import { useState } from 'react'
import { getTrack } from '../api/generated'
import { Comments } from '../components/Comments'
import { AnalysisNote } from '../components/analysis-note'
import { Button } from '../components/ui/button'
import { useCurrentUserId } from '../lib/current-user'
import { problemMessage } from '../lib/problem'
import { BlockButton } from '../safety/BlockDialog'
import { ReportButton } from '../safety/ReportDialog'
import { playQueue } from '../player/controller'
import { formatTime } from '../player/format'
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
      <h1 className="text-2xl font-semibold">{data.title}</h1>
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
      {me !== null && me !== data.owner_id && (
        <div className="mt-4 flex flex-wrap gap-x-4 text-sm">
          <ReportButton targetType="track" targetId={data.id} />
          <BlockButton userId={data.owner_id} displayName="the uploader" />
        </div>
      )}
      <Comments trackId={data.id} ownerId={data.owner_id} />
    </>
  )
}
