import { useTranslation } from 'react-i18next'
import { Link, useNavigate, type LinkProps } from '@tanstack/react-router'
import { useState, type MouseEvent } from 'react'
import { useMe } from '../lib/me'
import { signOut, useSignedIn } from '../lib/session'
import { cn } from '../lib/utils'
import { SidebarPlaylists } from '../playlists/SidebarPlaylists'
import { stopPlayback } from '../player/controller'
import { currentTrack, usePlayer } from '../player/store'
import { announcement, useUploadSignal } from '../upload/upload-signal'
import { Avatar } from './Avatar'
import { Cover } from './Cover'
import { Icon, type IconName } from './icons'

const ITEM =
  'group flex w-full items-center gap-3 rounded-xl px-3 py-2 text-left text-sm font-medium text-muted-foreground transition-colors hover:bg-muted hover:text-foreground'
/** The router sets data-status="active" (and aria-current) on the link of the open page. */
const ACTIVE =
  'data-[status=active]:bg-foreground data-[status=active]:text-background dark:data-[status=active]:bg-muted dark:data-[status=active]:text-foreground'
const GROUP = 'space-y-1 border-t border-border pt-4'
/**
 * A light ring for a while after the uploads change (D-095). A box shadow: it does not move
 * anything. It fades in and out, unless the system asks for less motion.
 */
const SIGNAL_RING = 'ring-2 ring-primary/40'
const SIGNAL_FADE =
  'motion-safe:transition-[color,background-color,box-shadow] motion-safe:duration-500 motion-reduce:transition-none'

function MenuLink({
  to,
  icon,
  children,
  className,
}: {
  to: LinkProps['to']
  icon: IconName
  children: string
  className?: string
}) {
  return (
    <Link
      to={to}
      activeOptions={{ exact: to === '/', includeSearch: false }}
      className={cn(ITEM, ACTIVE, className)}
    >
      <Icon name={icon} className="group-data-[status=active]:text-action" />
      {children}
    </Link>
  )
}

const LOGO_W = 'M5.5 12.5l3.7 12L13 15.5l2.1 6 2.1-6 3.8 9L24.5 10.5'

/**
 * A W whose last stroke ends in the point that sound waves leave, the motif of the generated
 * covers (D-065). The same drawing as public/favicon.svg: change both together.
 */
function Logo() {
  return (
    <Link to="/" className="flex items-center gap-2.5">
      <svg
        viewBox="0 0 32 32"
        aria-hidden="true"
        focusable="false"
        className="size-8 rounded-[9px] bg-foreground text-action dark:bg-action dark:text-action-foreground"
      >
        <g fill="none" stroke="currentColor" strokeWidth="2.2">
          <circle cx="24.5" cy="10.5" r="7" strokeOpacity=".7" />
          <circle cx="24.5" cy="10.5" r="12.2" strokeOpacity=".4" />
        </g>
        <g fill="none" strokeLinecap="round" strokeLinejoin="round">
          {/* In the colour of the tile: cuts the waves back from the letter. */}
          <path d={LOGO_W} strokeWidth="6.2" className="stroke-foreground dark:stroke-action" />
          <path d={LOGO_W} strokeWidth="2.9" stroke="currentColor" />
        </g>
        <circle cx="24.5" cy="10.5" r="3" fill="currentColor" />
      </svg>
      <span className="font-display text-xl font-bold tracking-tight">Watify</span>
    </Link>
  )
}

/** The menu on the left edge; on a phone a bar that stays at the top, whose button opens it. */
export function SideMenu() {
  const { t } = useTranslation()
  const [open, setOpen] = useState(false)
  const signedIn = useSignedIn()
  const uploadSignal = useUploadSignal()
  const ringed = signedIn && uploadSignal !== null

  // Following a link closes the phone menu; on wider screens `open` has no effect.
  function closeAfterLink(event: MouseEvent) {
    if (event.target instanceof Element && event.target.closest('a')) setOpen(false)
  }

  return (
    <div
      onClick={closeAfterLink}
      className="sticky top-0 z-30 shrink-0 border-b border-border bg-surface max-md:max-h-dvh max-md:overflow-y-auto md:z-auto md:flex md:h-dvh md:w-60 md:flex-col md:border-r md:border-b-0"
    >
      <div className="flex items-center justify-between px-4 py-3 md:px-6 md:pt-5 md:pb-6">
        <Logo />
        <button
          type="button"
          aria-expanded={open}
          aria-controls="side-menu"
          aria-label={open ? t('sideMenu.closeMenu') : t('sideMenu.openMenu')}
          onClick={() => {
            setOpen((now) => !now)
          }}
          className={cn(
            '-mr-2 rounded-full p-2 text-muted-foreground hover:bg-muted hover:text-foreground md:hidden',
            SIGNAL_FADE,
            // With the menu closed on a phone, the hint is on the button that opens it.
            ringed && !open && SIGNAL_RING,
          )}
        >
          <Icon name={open ? 'close' : 'menu'} className="size-6" />
        </button>
      </div>
      {/* The ring is not seen by a screen reader: the same change, in words (D-095). */}
      <div role="status" className="sr-only">
        {ringed && announcement(uploadSignal)}
      </div>
      <div
        id="side-menu"
        className={cn(
          'space-y-4 px-3 pb-4 md:flex md:min-h-0 md:flex-1 md:flex-col md:overflow-y-auto',
          !open && 'max-md:hidden',
        )}
      >
        <nav aria-label={t('sideMenu.main')} className="space-y-4">
          <div className="space-y-1">
            <MenuLink to="/" icon="home">
              {t('common.home')}
            </MenuLink>
            <MenuLink to="/search" icon="search">
              {t('common.search')}
            </MenuLink>
            <MenuLink to="/browse" icon="browse">
              {t('sideMenu.browse')}
            </MenuLink>
          </div>
          {signedIn && (
            <div className={GROUP}>
              <MenuLink
                to="/upload"
                icon="upload"
                className={cn(SIGNAL_FADE, ringed && SIGNAL_RING)}
              >
                {t('common.upload')}
              </MenuLink>
              <MenuLink to="/library" icon="library">
                {t('sideMenu.library')}
              </MenuLink>
              <MenuLink to="/uploads" icon="upload">
                {t('sideMenu.myUploads')}
              </MenuLink>
              <MenuLink to="/likes" icon="heart">
                {t('sideMenu.likedTracks')}
              </MenuLink>
              <MenuLink to="/history" icon="history">
                {t('sideMenu.history')}
              </MenuLink>
            </div>
          )}
        </nav>
        {signedIn && <SidebarPlaylists itemClass={ITEM} activeClass={ACTIVE} />}
        <nav aria-label={t('sideMenu.account')} className={GROUP}>
          {signedIn ? <AccountLinks /> : <GuestLinks />}
        </nav>
      </div>
      <NowPlayingCover />
    </div>
  )
}

function GuestLinks() {
  const { t } = useTranslation()
  return (
    <>
      <Link to="/login" className={cn(ITEM, ACTIVE)}>
        {t('common.logIn')}
      </Link>
      <Link to="/register" className={cn(ITEM, ACTIVE)}>
        {t('common.createAccount')}
      </Link>
      <MenuLink to="/settings" icon="settings">
        {t('common.settings')}
      </MenuLink>
    </>
  )
}

function AccountLinks() {
  const { t } = useTranslation()
  const me = useMe()
  const navigate = useNavigate()
  return (
    <>
      {me.data && (
        <Link
          to="/users/$userId"
          params={{ userId: me.data.id }}
          title={me.data.display_name}
          className={cn(ITEM, ACTIVE)}
        >
          <Avatar name={me.data.display_name} url={me.data.avatar_url} />
          <span className="min-w-0">
            <span className="block text-xs font-normal">{t('sideMenu.myProfile')}</span>
            <span className="block truncate">{me.data.display_name}</span>
          </span>
        </Link>
      )}
      <MenuLink to="/settings" icon="settings">
        {t('common.settings')}
      </MenuLink>
      {me.data?.role === 'admin' && (
        <MenuLink to="/admin/moderation" icon="moderation">
          {t('sideMenu.moderation')}
        </MenuLink>
      )}
      <button
        type="button"
        onClick={() => {
          // The last listen ends (`stop`) and is sent while the token still works.
          void stopPlayback()
            .then(signOut)
            .then(() => navigate({ to: '/login' }))
        }}
        className={ITEM}
      >
        {t('sideMenu.logOut')}
      </button>
    </>
  )
}

/**
 * The cover of the track in the player, next to its title there (D-065). On a phone the player
 * shows it itself. A pointer shortcut only: the title is the link for the keyboard.
 */
function NowPlayingCover() {
  const track = usePlayer(currentTrack)
  if (!track) return null
  return (
    <Link
      to="/tracks/$trackId"
      params={{ trackId: track.id }}
      aria-hidden="true"
      tabIndex={-1}
      className="m-3 shrink-0 self-center max-md:hidden"
    >
      {/* Smaller in a low window, so that the menu above it keeps its room. */}
      <Cover
        trackId={track.id}
        url={track.coverUrl}
        className="size-[clamp(5rem,calc(100dvh-34rem),13.5rem)] rounded-2xl shadow-lg"
      />
    </Link>
  )
}
