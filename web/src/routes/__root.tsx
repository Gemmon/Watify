import { useEffect } from 'react'
import { createRootRoute, Link, Outlet, useLocation } from '@tanstack/react-router'
import { Footer } from '../components/Footer'
import { SearchBox } from '../components/SearchBox'
import { SideMenu } from '../components/SideMenu'
import { restoreSession } from '../lib/session'
import { Player } from '../player/Player'
import { StageLights } from '../player/StageLights'
import { Sentry } from '../sentry'
import { abandonUnsubmitted, monitorUploads } from '../upload/manager'
import { UploadIndicator } from '../upload/UploadIndicator'

export const Route = createRootRoute({
  // The silent refresh on load (D-022): every route waits for it once, so a signed-in
  // visitor never sees the login form flash.
  beforeLoad: () => restoreSession(),
  component: RootLayout,
  errorComponent: ({ error }) => <CrashScreen error={error} />,
  notFoundComponent: () => (
    <>
      <h1 className="text-3xl font-bold">Page not found</h1>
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
      <h1 className="text-3xl font-bold">Something went wrong</h1>
      <p className="mt-2">Reload the page to try again.</p>
    </div>
  )
}

function RootLayout() {
  // The search page has its own field with filters, so the quick search steps aside there.
  const pathname = useLocation({ select: (location) => location.pathname })
  const onSearchPage = pathname === '/search'
  useEffect(monitorUploads, [])
  useEffect(() => {
    if (pathname !== '/upload') abandonUnsubmitted()
  }, [pathname])

  return (
    <div className="flex min-h-dvh flex-col md:flex-row">
      <a
        href="#main"
        className="sr-only focus:not-sr-only focus:absolute focus:left-2 focus:top-2 focus:z-40 focus:bg-background focus:p-2"
      >
        Skip to content
      </a>
      <SideMenu />
      <div className="isolate flex min-w-0 flex-1 flex-col">
        <StageLights />
        {/* On a phone only the menu bar stays at the top; the quick search scrolls away. */}
        {!onSearchPage && (
          <header className="border-b border-border bg-background px-4 py-3 sm:px-8 md:sticky md:top-0 md:z-20">
            <div className="mx-auto max-w-4xl">
              <SearchBox />
            </div>
          </header>
        )}
        <main id="main" className="w-full flex-1 px-4 py-8 sm:px-8">
          <div className="mx-auto max-w-4xl">
            <Outlet />
          </div>
        </main>
        <Footer />
        {/* The persistent audio player (plan.md § 11): in the layout, so it outlives navigation. */}
        <div className="sticky bottom-0 z-20">
          <UploadIndicator />
          <Player />
        </div>
      </div>
    </div>
  )
}
