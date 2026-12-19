import type { PlaylistCoverTrack } from '../api/generated'
import { coverArt } from '../lib/cover-art'
import { cn } from '../lib/utils'
import { Cover } from './Cover'

/**
 * A playlist's cover: the shape of a track's cover with two more sheets behind it, so a
 * playlist is told from a track at a glance (D-065). The sheets are the covers of its first
 * three tracks, the first in front and a strip of the others behind it (D-097). Sheets
 * without a track are drawn from the playlist's id. Set the width with `className`, and a
 * smaller rounding for small sizes with `coverClassName`; `large` takes the bigger pictures.
 */
export function PlaylistCover({
  playlistId,
  covers = [],
  large = false,
  className,
  coverClassName,
}: {
  playlistId: string
  covers?: readonly PlaylistCoverTrack[]
  large?: boolean
  className?: string
  coverClassName?: string
}) {
  const art = coverArt(playlistId)
  const [front, second, third] = covers
  return (
    <div aria-hidden="true" className={cn('flex aspect-square flex-col gap-[2%]', className)}>
      <Sheet track={third} color={art.band} className="mx-[14%]" />
      <Sheet track={second} color={art.base} className="mx-[7%]" />
      <Cover
        trackId={front?.track_id ?? playlistId}
        url={large ? front?.cover_512_url : front?.cover_256_url}
        className={cn('min-h-0 w-full flex-1 rounded-2xl', coverClassName)}
      />
    </div>
  )
}

/** The strip of a sheet behind the front one: the middle of its track's cover. */
function Sheet({
  track,
  color,
  className,
}: {
  track: PlaylistCoverTrack | undefined
  color: string
  className: string
}) {
  return (
    <div
      className={cn('h-[4%] overflow-hidden rounded-t-full', className)}
      style={{ background: color }}
    >
      {track && <Cover trackId={track.track_id} url={track.cover_256_url} className="size-full" />}
    </div>
  )
}
