import type { Track } from '../api/generated'
import type { QueueTrack } from '../player/store'
import { formatBpm } from '../upload/bpm'

export function toQueueTrack(track: Track): QueueTrack {
  return {
    id: track.id,
    title: track.title,
    coverUrl: track.media?.cover_512_url ?? null,
    coverVersion: track.media?.cover_version ?? null,
    bpm: track.effective.bpm ?? null,
  }
}

/** Genre and BPM as one line, or null when the track has neither yet. */
export function trackMeta(track: Track): string | null {
  const parts: string[] = []
  if (track.effective.genre) {
    parts.push(
      track.effective.style
        ? `${track.effective.genre} / ${track.effective.style}`
        : track.effective.genre,
    )
  }
  if (track.effective.bpm != null) parts.push(`${formatBpm(track.effective.bpm)} BPM`)
  return parts.length > 0 ? parts.join(' · ') : null
}
