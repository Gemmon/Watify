import { createRootRoute, Link, Outlet, useNavigate } from '@tanstack/react-router'
import { Button } from '../components/ui/button'
import { restoreSession, signOut, useSignedIn } from '../lib/session'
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
        <nav aria-label="Account" className="flex items-center gap-4 text-sm">
          {signedIn ? (
            <Button
              variant="outline"
              onClick={() => {
                void signOut().then(() => navigate({ to: '/login' }))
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
      <main id="main" className="mx-auto w-full max-w-md flex-1 px-6 py-8">
        <Outlet />
      </main>
      {/* The persistent audio player mounts here (plan.md § 11), so it outlives navigation. */}
      <footer aria-label="Player" data-slot="player" className="border-t border-border" />
    </div>
  )
}
