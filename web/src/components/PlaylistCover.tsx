import { coverArt } from '../lib/cover-art'
import { cn } from '../lib/utils'
import { Cover } from './Cover'

/**
 * A playlist's cover: the shape of a track's cover with two more sheets behind it, so a
 * playlist is told from a track at a glance (D-065). The API has no playlist image yet;
 * without `url` the art comes from the playlist's id. Set the width with `className`, and
 * a smaller rounding for small sizes with `coverClassName`.
 */
export function PlaylistCover({
  playlistId,
  url,
  className,
  coverClassName,
}: {
  playlistId: string
  url?: string | null
  className?: string
  coverClassName?: string
}) {
  const art = coverArt(playlistId)
  return (
    <div aria-hidden="true" className={cn('flex aspect-square flex-col gap-[2%]', className)}>
      <div className="mx-[14%] h-[4%] rounded-t-full" style={{ background: art.band }} />
      <div className="mx-[7%] h-[4%] rounded-t-full" style={{ background: art.base }} />
      <Cover
        trackId={playlistId}
        url={url}
        className={cn('min-h-0 w-full flex-1 rounded-2xl', coverClassName)}
      />
    </div>
  )
}
