import { Link } from '@tanstack/react-router'
import type { KeyboardEvent, ReactNode } from 'react'
import type { Track } from '../api/generated'
import { playQueue } from '../player/controller'
import { toQueueTrack, trackMeta } from '../lib/tracks'
import { Button } from './ui/button'

/** Up, Down, Home and End move between the rows' title links (Tab still reaches every control). */
function moveBetweenRows(event: KeyboardEvent<HTMLUListElement>) {
  const target = event.target
  if (!(target instanceof HTMLElement) || !target.hasAttribute('data-row-link')) return
  const links = Array.from(event.currentTarget.querySelectorAll<HTMLElement>('[data-row-link]'))
  const at = links.indexOf(target)
  let to = -1
  if (event.key === 'ArrowDown') to = Math.min(links.length - 1, at + 1)
  else if (event.key === 'ArrowUp') to = Math.max(0, at - 1)
  else if (event.key === 'Home') to = 0
  else if (event.key === 'End') to = links.length - 1
  if (to < 0) return
  event.preventDefault()
  links[to]?.focus()
}

interface Props {
  tracks: Track[]
  /** Accessible name of the list. */
  label: string
  /** Listen-event source of a play from this list (D-042, D-058). */
  source: string
  /** Extra controls at the end of a row. */
  actions?: (track: Track, index: number) => ReactNode
}

/**
 * Tracks as a list: a title link and a Play button per row, which plays the whole list from
 * that row. Keyboard: Tab through the controls, or the arrow keys between the title links.
 */
export function TrackList({ tracks, label, source, actions }: Props) {
  const queue = tracks.map(toQueueTrack)
  return (
    <ul className="divide-y divide-border" aria-label={label} onKeyDown={moveBetweenRows}>
      {tracks.map((track, index) => {
        const meta = trackMeta(track)
        return (
          <li key={`${track.id}-${String(index)}`} className="flex items-center gap-3 py-2">
            {track.media?.cover_256_url ? (
              <img
                src={track.media.cover_256_url}
                alt=""
                className="size-10 shrink-0 rounded object-cover"
              />
            ) : (
              <div aria-hidden="true" className="size-10 shrink-0 rounded bg-muted" />
            )}
            <div className="min-w-0 flex-1">
              <Link
                to="/tracks/$trackId"
                params={{ trackId: track.id }}
                data-row-link=""
                className="block truncate underline-offset-4 hover:underline"
              >
                {track.title}
              </Link>
              {meta && <p className="truncate text-sm text-muted-foreground">{meta}</p>}
            </div>
            <Button
              variant="outline"
              aria-label={`Play ${track.title}`}
              onClick={() => {
                playQueue(queue, index, source)
              }}
            >
              Play
            </Button>
            {actions?.(track, index)}
          </li>
        )
      })}
    </ul>
  )
}
