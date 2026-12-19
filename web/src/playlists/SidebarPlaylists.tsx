import { Link } from '@tanstack/react-router'
import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { PlaylistCover } from '../components/PlaylistCover'
import { Icon } from '../components/icons'
import { formatNumber } from '../lib/format'
import { useMyPlaylists } from '../lib/queries'
import { cn } from '../lib/utils'
import { visibilityLabel } from './visibility'

/** Playlists the side menu lists; the rest are one click away in the library. */
export const SIDEBAR_PLAYLISTS = 8

/**
 * The signed-in user's newest playlists in the side menu (D-087), each a link to its page.
 * Nothing while they have none, or while the read is pending or failed: the library stays
 * the place to make one and to see an error.
 */
export function SidebarPlaylists({
  itemClass,
  activeClass,
}: {
  itemClass: string
  activeClass: string
}) {
  const { t } = useTranslation()
  const headingId = useId()
  const playlists = useMyPlaylists()
  const own = (playlists.data ?? []).filter((playlist) => !playlist.removed)
  if (own.length === 0) return null
  const shown = own.slice(0, SIDEBAR_PLAYLISTS)
  return (
    <section aria-labelledby={headingId} className="space-y-1 border-t border-border pt-4">
      <h2
        id={headingId}
        className="px-3 pb-1 text-xs font-semibold tracking-wide text-muted-foreground uppercase"
      >
        {t('sideMenu.playlists')}
      </h2>
      <ul className="space-y-0.5">
        {shown.map((playlist) => (
          <li key={playlist.id}>
            <Link
              to="/playlists/$playlistId"
              params={{ playlistId: playlist.id }}
              className={cn(itemClass, activeClass, 'py-1.5')}
            >
              <PlaylistCover
                playlistId={playlist.id}
                covers={playlist.covers}
                className="size-7 shrink-0"
                coverClassName="rounded-sm"
              />
              <span className="min-w-0 flex-1 truncate">{playlist.title}</span>
              {playlist.visibility !== 'public' && (
                <>
                  <Icon
                    name={playlist.visibility === 'private' ? 'lock' : 'link'}
                    className="size-3.5 opacity-70"
                  />
                  <span className="sr-only">, {visibilityLabel(playlist.visibility)}</span>
                </>
              )}
            </Link>
          </li>
        ))}
      </ul>
      {own.length > shown.length && (
        <Link to="/library" className={cn(itemClass, 'py-1.5 text-xs')}>
          {t('sideMenu.allPlaylists', { value: formatNumber(own.length) })}
        </Link>
      )}
    </section>
  )
}
