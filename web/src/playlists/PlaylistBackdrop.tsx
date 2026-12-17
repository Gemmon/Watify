import type { Track } from '../api/generated'
import { Cover } from '../components/Cover'
import { currentTrack, usePlayer } from '../player/store'

/**
 * The track that gives a playlist its colour (D-087): the one playing, when it is in the
 * playlist, else the first one. Null for an empty playlist.
 */
function useLeadTrack(tracks: readonly Track[]): Track | null {
  const playingId = usePlayer((state) => currentTrack(state)?.id)
  return tracks.find((track) => track.id === playingId) ?? tracks[0] ?? null
}

/**
 * The blurred picture behind the playlist's header: the lead track's cover, which fades in
 * when the music moves to another track of the playlist. Without tracks, the playlist's own
 * generated art.
 */
export function PlaylistBackdrop({
  playlistId,
  tracks,
}: {
  playlistId: string
  tracks: readonly Track[]
}) {
  const lead = useLeadTrack(tracks)
  const id = lead?.id ?? playlistId
  return (
    <div
      key={id}
      data-testid="playlist-backdrop"
      data-track-id={lead?.id ?? ''}
      className="backdrop-in size-full"
    >
      <Cover trackId={id} url={lead?.media?.cover_512_url ?? null} className="size-full" />
    </div>
  )
}
