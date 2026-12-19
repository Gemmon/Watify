import { formatNumber } from '../lib/format'
import { useTranslation } from 'react-i18next'
import { Link } from '@tanstack/react-router'
import type { ReactNode } from 'react'
import type { Playlist } from '../api/generated'
import { visibilityLabel } from '../playlists/visibility'
import { Icon } from './icons'
import { PlaylistCover } from './PlaylistCover'

/** The link's ::after covers the whole tile. */
const TILE_LINK =
  'block truncate font-semibold after:absolute after:inset-0 after:rounded-2xl focus-visible:outline-none focus-visible:after:outline-2 focus-visible:after:outline-primary'

function Tile({ cover, children }: { cover: ReactNode; children: ReactNode }) {
  return (
    <li className="relative rounded-2xl border border-border bg-surface p-3 transition-colors hover:bg-muted/60">
      {cover}
      <div className="mt-3">{children}</div>
    </li>
  )
}

/** Playlists as tiles with covers. `withLikes` puts the liked tracks first (the library). */
export function PlaylistGrid({
  playlists,
  label,
  withLikes = false,
}: {
  playlists: Playlist[]
  label: string
  withLikes?: boolean
}) {
  const { t } = useTranslation()
  return (
    <ul
      aria-label={label}
      className="grid grid-cols-2 gap-3 sm:grid-cols-3 sm:gap-4 lg:grid-cols-4"
    >
      {withLikes && (
        <Tile
          cover={
            <div className="flex aspect-square items-center justify-center rounded-2xl bg-action text-action-foreground">
              <Icon name="heart" className="size-1/3 fill-current" />
            </div>
          }
        >
          <Link to="/likes" className={TILE_LINK}>
            {t('playlistGrid.likedTracks')}
          </Link>
        </Tile>
      )}
      {playlists.map((playlist) => (
        <Tile
          key={playlist.id}
          cover={<PlaylistCover playlistId={playlist.id} covers={playlist.covers} large />}
        >
          <Link
            to="/playlists/$playlistId"
            params={{ playlistId: playlist.id }}
            className={TILE_LINK}
          >
            {playlist.title}
          </Link>
          <p className="flex items-center gap-1.5 text-sm text-muted-foreground">
            {t('playlistGrid.trackCount', {
              count: playlist.track_count,
              number: formatNumber(playlist.track_count),
            })}
            {playlist.visibility !== 'public' && (
              <>
                <Icon
                  name={playlist.visibility === 'private' ? 'lock' : 'link'}
                  className="size-3.5"
                />
                <span className="sr-only">{visibilityLabel(playlist.visibility)}</span>
              </>
            )}
          </p>
          {playlist.removed && (
            <p className="text-sm text-danger">{t('playlistGrid.removedByAModerator')}</p>
          )}
        </Tile>
      ))}
    </ul>
  )
}
