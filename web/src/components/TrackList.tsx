import { useTranslation } from 'react-i18next'
import { Link } from '@tanstack/react-router'
import { useState, type KeyboardEvent, type ReactNode } from 'react'
import type { Track } from '../api/generated'
import { playQueue, togglePlay } from '../player/controller'
import { formatTime } from '../player/format'
import { useQueueRow } from '../player/queue-row'
import { currentTrack, usePlayer } from '../player/store'
import { toQueueTrack, trackMeta } from '../lib/tracks'
import { cn } from '../lib/utils'
import { Cover } from './Cover'
import { TrackCounts } from './TrackCounts'
import { Icon, PlayingBars } from './icons'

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
  rowKey?: (track: Track, index: number) => string
  details?: (track: Track) => ReactNode
  canPlay?: (track: Track) => boolean
  /** Extra controls at the end of a row. */
  actions?: (track: Track, index: number) => ReactNode
  /** Rows can be dragged to another place (a playlist's owner, D-087); indexes in `tracks`.
   * Dragging needs a pointer, so the list should offer buttons for the same move. */
  onMove?: (from: number, to: number) => void
  /** Mark the track that is playing. Off in the history, where one track can fill many rows:
   * there every button just plays from its row. */
  markCurrent?: boolean
}

/**
 * Tracks as a list: the whole row opens the track, and the button on the cover plays the list
 * from that row. On the row that is playing from this same list the button pauses and resumes.
 * Keyboard: Tab through the controls, or the arrow keys between the title links.
 */
export function TrackList({
  tracks,
  label,
  source,
  rowKey,
  details,
  canPlay,
  actions,
  onMove,
  markCurrent = true,
}: Props) {
  const { t } = useTranslation()
  const [dragged, setDragged] = useState<number | null>(null)
  const [over, setOver] = useState<number | null>(null)
  const positions = new Map<number, number>()
  const queue = tracks.flatMap((track, index) => {
    if (canPlay && !canPlay(track)) return []
    positions.set(index, positions.size)
    return [toQueueTrack(track)]
  })
  const currentId = usePlayer((state) => currentTrack(state)?.id)
  const playing = usePlayer((state) => state.playing)
  const currentRow = useQueueRow(queue, source)
  return (
    <ul
      className="isolate divide-y divide-border overflow-hidden rounded-2xl border border-border bg-surface"
      aria-label={label}
      onKeyDown={moveBetweenRows}
    >
      {tracks.map((track, index) => {
        const meta = trackMeta(track)
        const isCurrent = markCurrent && track.id === currentId
        const position = positions.get(index)
        const isRow = markCurrent && position !== undefined && position === currentRow
        const isPlaying = isRow && playing
        return (
          <li
            key={rowKey?.(track, index) ?? `${track.id}-${String(index)}`}
            className={cn(
              'group relative flex items-center gap-3 px-3 py-2.5 transition-colors hover:bg-muted/60 sm:gap-4 sm:px-4',
              dragged === index && 'opacity-50',
              over === index &&
                dragged !== null &&
                dragged !== index &&
                (dragged < index
                  ? 'shadow-[inset_0_-3px_0_var(--primary)]'
                  : 'shadow-[inset_0_3px_0_var(--primary)]'),
            )}
            {...(onMove && {
              draggable: true,
              onDragStart: (event) => {
                event.dataTransfer.effectAllowed = 'move'
                setDragged(index)
              },
              onDragOver: (event) => {
                if (dragged === null) return
                event.preventDefault()
                event.dataTransfer.dropEffect = 'move'
                setOver(index)
              },
              onDrop: (event) => {
                event.preventDefault()
                if (dragged !== null && dragged !== index) onMove(dragged, index)
                setDragged(null)
                setOver(null)
              },
              onDragEnd: () => {
                setDragged(null)
                setOver(null)
              },
            })}
          >
            <Cover
              trackId={track.id}
              url={track.media?.cover_256_url}
              className="size-12 shrink-0 rounded-lg"
            />
            <div className="flex min-w-0 flex-1 flex-col gap-1 sm:flex-row sm:items-center sm:gap-4">
              <div className="min-w-0 flex-1">
                {/* The link's ::after covers the row; the other controls sit above it (z-10). */}
                <Link
                  to="/tracks/$trackId"
                  params={{ trackId: track.id }}
                  data-row-link=""
                  aria-current={isCurrent ? 'true' : undefined}
                  className={cn(
                    'block truncate font-semibold after:absolute after:inset-0 focus-visible:outline-none focus-visible:after:rounded-2xl focus-visible:after:outline-2 focus-visible:after:-outline-offset-2 focus-visible:after:outline-primary',
                    isCurrent && 'text-primary',
                  )}
                >
                  {track.title}
                </Link>
                {meta && <p className="truncate text-sm text-muted-foreground">{meta}</p>}
                {details?.(track)}
              </div>
              <div className="flex flex-wrap gap-x-2 text-xs text-muted-foreground tabular-nums sm:justify-end sm:text-sm">
                <TrackCounts stats={track.stats} compact />
                {track.duration_ms != null && <span>{formatTime(track.duration_ms)}</span>}
              </div>
            </div>
            {/* After the link in the DOM, so Tab reaches the title first; drawn over the cover. */}
            {position !== undefined && (
              <button
                type="button"
                aria-label={`${isPlaying ? t('common.pause') : t('common.play')} ${track.title}`}
                onClick={() => {
                  if (isRow) togglePlay()
                  else playQueue(queue, position, source)
                }}
                className={cn(
                  'absolute top-1/2 left-3 z-10 flex size-12 -translate-y-1/2 items-center justify-center rounded-lg bg-black/50 text-white transition-opacity focus-visible:opacity-100 sm:left-4',
                  !isRow &&
                    'pointer-fine:opacity-0 pointer-fine:group-hover:opacity-100 pointer-fine:focus-visible:opacity-100',
                )}
              >
                {isPlaying ? <PlayingBars /> : <Icon name="play" />}
              </button>
            )}
            {actions && <div className="relative z-10 shrink-0">{actions(track, index)}</div>}
          </li>
        )
      })}
    </ul>
  )
}
