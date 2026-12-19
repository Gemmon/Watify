import { PageTitle } from '../i18n/PageTitle'
import { useTranslation } from 'react-i18next'
import { changeLanguage, preferredLanguage } from '../i18n'
import {
  decideRedirect,
  readChoice,
  readEnvironment,
  redirectEnabled,
} from '../lib/android-download'
import { useMe } from '../lib/me'
import { useEffect } from 'react'
import { createRootRoute, Link, Outlet, redirect, useLocation } from '@tanstack/react-router'
import { GoogleReturn } from '../auth/GoogleReturn'
import { Footer } from '../components/Footer'
import { SearchBox } from '../components/SearchBox'
import { SideMenu } from '../components/SideMenu'
import { restoreSession } from '../lib/session'
import { Player } from '../player/Player'
import { StageLights } from '../player/StageLights'
import { Sentry } from '../sentry'
import { abandonUnsubmitted, monitorUploads } from '../upload/manager'

// The Android download redirect is for the first page load only, never for navigation inside the app.
let firstLoad = true

export const Route = createRootRoute({
  beforeLoad: ({ location }) => {
    if (firstLoad) {
      firstLoad = false
      // Before anything renders (plan android-website-distribution § 7): a phone is sent to
      // /download once, and the build flag keeps this off until the first release exists.
      const target = decideRedirect({
        enabled: redirectEnabled(),
        environment: readEnvironment(),
        location,
        choice: readChoice(),
      })
      if (target) redirect({ to: '/download', search: target, replace: true, throw: true })
    }
    // The silent refresh on load (D-022): every route waits for it once, so a signed-in
    // visitor never sees the login form flash.
    return restoreSession()
  },
  component: RootLayout,
  errorComponent: ({ error }) => <CrashScreen error={error} />,
  notFoundComponent: NotFound,
})

function NotFound() {
  const { t } = useTranslation()
  return (
    <>
      <title>{t('layout.pageTitle', { page: t('layout.pageNotFound') })}</title>
      <h1 className="text-3xl font-bold">{t('layout.pageNotFound')}</h1>
      <p className="mt-2">
        <Link to="/" className="text-primary underline">
          {t('layout.goToTheHomePage')}
        </Link>
      </p>
    </>
  )
}

function CrashScreen({ error }: { error: unknown }) {
  const { t } = useTranslation()
  Sentry.captureException(error)
  return (
    <div role="alert">
      <title>{t('layout.pageTitle', { page: t('layout.somethingWentWrong') })}</title>
      <h1 className="text-3xl font-bold">{t('layout.somethingWentWrong')}</h1>
      <p className="mt-2">{t('layout.reloadThePageToTryAgain')}</p>
    </div>
  )
}

function RootLayout() {
  const { t } = useTranslation()
  // The search page has its own field with filters, so the quick search steps aside there.
  const pathname = useLocation({ select: (location) => location.pathname })
  const onSearchPage = pathname === '/search'
  const locale = useMe().data?.locale
  useEffect(() => {
    void changeLanguage(locale ?? preferredLanguage()).catch((error: unknown) =>
      Sentry.captureException(error),
    )
  }, [locale])
  useEffect(monitorUploads, [])
  useEffect(() => {
    if (pathname !== '/upload') abandonUnsubmitted()
  }, [pathname])

  return (
    <div className="flex min-h-dvh flex-col md:flex-row">
      <PageTitle />
      <a
        href="#main"
        className="sr-only focus:not-sr-only focus:absolute focus:left-2 focus:top-2 focus:z-40 focus:bg-background focus:p-2"
      >
        {t('layout.skipToContent')}
      </a>
      <GoogleReturn />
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
          <Player />
        </div>
      </div>
    </div>
  )
}
