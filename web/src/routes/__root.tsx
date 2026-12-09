import { createRootRoute, Link, Outlet, useNavigate } from '@tanstack/react-router'
import { Button } from '../components/ui/button'
import { useMe } from '../lib/me'
import { restoreSession, signOut, useSignedIn } from '../lib/session'
import { stopPlayback } from '../player/controller'
import { Player } from '../player/Player'
import { Sentry } from '../sentry'

export const Route = createRootRoute({
  // The silent refresh on load (D-022): every route waits for it once, so a signed-in
  // visitor never sees the login form flash.
  beforeLoad: () => restoreSession(),
  component: RootLayout,
  errorComponent: ({ error }) => <CrashScreen error={error} />,
  notFoundComponent: () => (
    <>
      <h1 className="text-2xl font-semibold">Page not found</h1>
      <p className="mt-2">
        <Link to="/" className="text-primary underline">
          Go to the home page
        </Link>
      </p>
    </>
  ),
})

function CrashScreen({ error }: { error: unknown }) {
  Sentry.captureException(error)
  return (
    <div role="alert">
      <h1 className="text-2xl font-semibold">Something went wrong</h1>
      <p className="mt-2">Reload the page to try again.</p>
    </div>
  )
}

function RootLayout() {
  const signedIn = useSignedIn()
  const me = useMe()
  const navigate = useNavigate()

  return (
    <div className="flex min-h-screen flex-col">
      <a
        href="#main"
        className="sr-only focus:not-sr-only focus:absolute focus:left-2 focus:top-2 focus:bg-background focus:p-2"
      >
        Skip to content
      </a>
      <header className="flex items-center justify-between border-b border-border px-6 py-3">
        <Link to="/" className="text-lg font-semibold">
          Watify
        </Link>
        <nav aria-label="Main" className="flex items-center gap-4 text-sm">
          <Link to="/" className="underline-offset-4 hover:underline">
            Home
          </Link>
          <Link to="/search" className="underline-offset-4 hover:underline">
            Search
          </Link>
          <Link to="/browse" className="underline-offset-4 hover:underline">
            Browse
          </Link>
          {signedIn && (
            <>
              <Link to="/upload" className="underline-offset-4 hover:underline">
                Upload
              </Link>
              <Link to="/library" className="underline-offset-4 hover:underline">
                Library
              </Link>
              <Link to="/likes" className="underline-offset-4 hover:underline">
                Liked tracks
              </Link>
              <Link to="/settings" className="underline-offset-4 hover:underline">
                Settings
              </Link>
              {me.data?.role === 'admin' && (
                <Link to="/admin/moderation" className="underline-offset-4 hover:underline">
                  Moderation
                </Link>
              )}
            </>
          )}
        </nav>
        <nav aria-label="Account" className="flex items-center gap-4 text-sm">
          {signedIn ? (
            <Button
              variant="outline"
              onClick={() => {
                // The last listen ends (`stop`) and is sent while the token still works.
                void stopPlayback()
                  .then(signOut)
                  .then(() => navigate({ to: '/login' }))
              }}
            >
              Log out
            </Button>
          ) : (
            <>
              <Link to="/login" className="underline">
                Log in
              </Link>
              <Link to="/register" className="underline">
                Create account
              </Link>
            </>
          )}
        </nav>
      </header>
      <main id="main" className="mx-auto w-full max-w-3xl flex-1 px-6 py-8">
        <Outlet />
      </main>
      {/* The persistent audio player (plan.md § 11): in the layout, so it outlives navigation. */}
      <footer className="sticky bottom-0 border-t border-border bg-background">
        <nav
          aria-label="Legal"
          className="flex flex-wrap gap-x-4 px-6 py-1 text-xs text-muted-foreground"
        >
          <Link to="/legal/$doc" params={{ doc: 'terms' }} className="underline">
            Terms
          </Link>
          <Link to="/legal/$doc" params={{ doc: 'privacy' }} className="underline">
            Privacy
          </Link>
          <Link to="/legal/$doc" params={{ doc: 'copyright' }} className="underline">
            Copyright
          </Link>
          <Link to="/account-deletion" className="underline">
            Delete your account
          </Link>
        </nav>
        <Player />
      </footer>
    </div>
  )
}
