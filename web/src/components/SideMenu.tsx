import { Link, useNavigate, type LinkProps } from '@tanstack/react-router'
import { useState, type MouseEvent, type ReactNode } from 'react'
import { useMe } from '../lib/me'
import { signOut, useSignedIn } from '../lib/session'
import { setTheme, THEMES, useTheme } from '../lib/theme'
import { cn } from '../lib/utils'
import { stopPlayback } from '../player/controller'
import { Avatar } from './Avatar'
import { Icon, type IconName } from './icons'

const ITEM =
  'group flex w-full items-center gap-3 rounded-xl px-3 py-2 text-left text-sm font-medium text-muted-foreground transition-colors hover:bg-muted hover:text-foreground'
/** The router sets data-status="active" (and aria-current) on the link of the open page. */
const ACTIVE =
  'data-[status=active]:bg-foreground data-[status=active]:text-background dark:data-[status=active]:bg-muted dark:data-[status=active]:text-foreground'
const GROUP = 'space-y-1 border-t border-border pt-4'

function MenuLink({
  to,
  icon,
  children,
}: {
  to: LinkProps['to']
  icon: IconName
  children: string
}) {
  return (
    <Link
      to={to}
      activeOptions={{ exact: to === '/', includeSearch: false }}
      className={cn(ITEM, ACTIVE)}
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
  const [open, setOpen] = useState(false)
  const signedIn = useSignedIn()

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
          aria-label={open ? 'Close menu' : 'Open menu'}
          onClick={() => {
            setOpen((now) => !now)
          }}
          className="-mr-2 rounded-full p-2 text-muted-foreground hover:bg-muted hover:text-foreground md:hidden"
        >
          <Icon name={open ? 'close' : 'menu'} className="size-6" />
        </button>
      </div>
      <div
        id="side-menu"
        className={cn(
          'space-y-4 px-3 pb-4 md:flex md:min-h-0 md:flex-1 md:flex-col md:overflow-y-auto',
          !open && 'max-md:hidden',
        )}
      >
        <nav aria-label="Main" className="space-y-4">
          <div className="space-y-1">
            <MenuLink to="/" icon="home">
              Home
            </MenuLink>
            <MenuLink to="/search" icon="search">
              Search
            </MenuLink>
            <MenuLink to="/browse" icon="browse">
              Browse
            </MenuLink>
          </div>
          {signedIn && (
            <div className={GROUP}>
              <MenuLink to="/upload" icon="upload">
                Upload
              </MenuLink>
              <MenuLink to="/library" icon="library">
                Library
              </MenuLink>
              <MenuLink to="/likes" icon="heart">
                Liked tracks
              </MenuLink>
            </div>
          )}
        </nav>
        <nav aria-label="Account" className={GROUP}>
          {signedIn ? <AccountLinks /> : <GuestLinks />}
        </nav>
        <div className="space-y-4 border-t border-border px-3 pt-4 md:mt-auto">
          <ThemePicker />
          <LegalLinks />
        </div>
      </div>
    </div>
  )
}

function GuestLinks() {
  return (
    <>
      <Link to="/login" className={cn(ITEM, ACTIVE)}>
        Log in
      </Link>
      <Link to="/register" className={cn(ITEM, ACTIVE)}>
        Create account
      </Link>
    </>
  )
}

function AccountLinks() {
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
            <span className="block text-xs font-normal">My profile</span>
            <span className="block truncate">{me.data.display_name}</span>
          </span>
        </Link>
      )}
      <MenuLink to="/settings" icon="settings">
        Settings
      </MenuLink>
      {me.data?.role === 'admin' && (
        <MenuLink to="/admin/moderation" icon="moderation">
          Moderation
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
        Log out
      </button>
    </>
  )
}

const THEME_LABEL = { light: 'Light', dark: 'Dark', system: 'System' } as const

function ThemePicker() {
  const theme = useTheme((state) => state.theme)
  return (
    <fieldset>
      <legend className="mb-1 text-xs font-medium text-muted-foreground">Theme</legend>
      <div className="flex rounded-full bg-muted p-0.5">
        {THEMES.map((option) => (
          <label
            key={option}
            className="flex-1 cursor-pointer rounded-full px-1.5 py-1 text-center text-xs font-medium text-muted-foreground transition-colors hover:text-foreground has-checked:bg-surface has-checked:text-foreground has-checked:shadow-sm has-focus-visible:outline-2 has-focus-visible:outline-primary"
          >
            <input
              type="radio"
              name="theme"
              value={option}
              checked={theme === option}
              onChange={() => {
                setTheme(option)
              }}
              className="sr-only"
            />
            {THEME_LABEL[option]}
          </label>
        ))}
      </div>
    </fieldset>
  )
}

function LegalLink({ children, ...link }: { children: ReactNode } & LinkProps) {
  return (
    <Link {...link} className="underline-offset-4 hover:text-foreground hover:underline">
      {children}
    </Link>
  )
}

function LegalLinks() {
  return (
    <nav
      aria-label="Legal"
      className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-muted-foreground"
    >
      <LegalLink to="/legal/$doc" params={{ doc: 'terms' }}>
        Terms
      </LegalLink>
      <LegalLink to="/legal/$doc" params={{ doc: 'privacy' }}>
        Privacy
      </LegalLink>
      <LegalLink to="/legal/$doc" params={{ doc: 'copyright' }}>
        Copyright
      </LegalLink>
      <LegalLink to="/account-deletion">Delete your account</LegalLink>
    </nav>
  )
}
