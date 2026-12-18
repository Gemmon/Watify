import { expect, test, type Browser, type BrowserContext, type Page } from '@playwright/test'

/**
 * The one-time redirect of Android phones to /download (plan android-website-distribution § 7).
 * The preview server is built with VITE_ANDROID_DOWNLOAD_REDIRECT=true (playwright.config.ts).
 * The API is mocked, so the tests do not depend on a release and do not count against the
 * download endpoints' rate limit (60 per client address per hour).
 */

const PHONE =
  'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36'
const TABLET =
  'Mozilla/5.0 (Linux; Android 14; SM-X710) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'
const IPHONE =
  'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1'
const GOOGLEBOT =
  'Mozilla/5.0 (Linux; Android 6.0.1; Nexus 5X Build/MMB29P) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.85 Mobile Safari/537.36 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)'
const DEEP_LINK = '/playlists/00000000-0000-7000-8000-000000000001'

const release = {
  version_code: 10200,
  version_name: '1.2.0',
  min_sdk: 26,
  size_bytes: 24_600_000,
  sha256: 'ab'.repeat(32),
  signing_cert_sha256: '6C:60:F5:C2:74:00:B1:8C',
  released_at: '2026-12-20T10:00:00Z',
  notes: 'First release.',
  download_url: 'https://storage.example/watify.apk?signature=x',
  download_expires_at: '2026-12-20T11:00:00Z',
}

/**
 * A context with this agent. Playwright's browser reports navigator.webdriver, and the check
 * treats a driven browser as a bot, so the tests that expect a redirect hide it from this
 * context only.
 *
 * Playwright swaps the User-Agent string but not User-Agent Client Hints: navigator.userAgentData
 * still names the runner's own platform (Linux, not mobile), and the check trusts the hints
 * first. Every context hides them, so the check reads the agent under test; the unit tests
 * cover the hints.
 */
async function open(browser: Browser, userAgent: string, hideWebdriver = true) {
  const context = await browser.newContext({ userAgent })
  await context.addInitScript(() => {
    Object.defineProperty(navigator, 'userAgentData', { get: () => undefined })
  })
  if (hideWebdriver) {
    await context.addInitScript(() => {
      Object.defineProperty(navigator, 'webdriver', { get: () => false })
    })
  }
  await mockApi(context)
  return context
}

async function mockApi(context: BrowserContext) {
  await context.route(
    (url) => url.pathname.startsWith('/api/'),
    (route) => {
      const path = new URL(route.request().url()).pathname
      if (path === '/api/app/android') return route.fulfill({ json: release })
      return route.fulfill({ status: 401, json: { title: 'Unauthorized', status: 401 } })
    },
  )
}

/**
 * The page stays where it was opened. The redirect runs before anything renders, so once the
 * footer is on screen the address is final and a wrong redirect cannot still be pending.
 */
async function expectStays(page: Page, path: string) {
  await expect(page.getByRole('link', { name: 'Android app' })).toBeVisible()
  await expect(page).toHaveURL(path)
}

test('an Android phone on a deep link lands on /download and can go back, once', async ({
  browser,
}) => {
  const context = await open(browser, PHONE)
  const page = await context.newPage()
  await page.goto(DEEP_LINK)
  await expect(page).toHaveURL(/\/download\?next=/)
  expect(new URL(page.url()).searchParams.get('next')).toBe(DEEP_LINK)
  await expect(page.getByRole('heading', { name: 'Watify for Android' })).toBeVisible()
  await expect(page.getByText('1.2.0')).toBeVisible()
  await expect(page.getByRole('link', { name: 'Download the app' })).toHaveAttribute(
    'href',
    '/api/app/android/apk',
  )

  await page.getByRole('link', { name: 'Continue in the browser' }).click()
  await expect(page).toHaveURL(DEEP_LINK)
  expect(await page.evaluate(() => localStorage.getItem('watify.android-download'))).toBe('browser')

  // The next visit, in a new page of the same browser, is not redirected.
  const again = await context.newPage()
  await again.goto(DEEP_LINK)
  await expectStays(again, DEEP_LINK)
  await context.close()
})

test('the redirect happens on the first load only, not when moving inside the app', async ({
  browser,
}) => {
  const context = await open(browser, PHONE)
  const page = await context.newPage()
  await page.goto('/download')
  // Moving to another page of the app never sends the phone back to /download, though it has
  // not chosen yet: the redirect is for the first page load only.
  await page.getByRole('link', { name: 'Browse', exact: true }).first().click()
  await expect(page).toHaveURL(/\/browse/)
  await context.close()
})

test('the pages that must open as they are are not redirected', async ({ browser }) => {
  const context = await open(browser, PHONE)
  for (const path of ['/legal/terms', '/account-deletion', '/verify-email?token=abc']) {
    const page = await context.newPage()
    await page.goto(path)
    await expectStays(page, path)
    await page.close()
  }
  await context.close()
})

test('the footer link reaches /download without any redirect', async ({ page }) => {
  await mockApi(page.context())
  await page.goto('/')
  await page.getByRole('link', { name: 'Android app' }).click()
  await expect(page).toHaveURL(/\/download$/)
  await expect(page.getByText('The app is for Android phones')).toBeVisible()
})

for (const [name, userAgent] of [
  ['an Android tablet', TABLET],
  ['an iPhone', IPHONE],
  ["Googlebot's smartphone agent", GOOGLEBOT],
] as const) {
  test(`${name} is never redirected`, async ({ browser }) => {
    const context = await open(browser, userAgent)
    const page = await context.newPage()
    await page.goto(DEEP_LINK)
    await expectStays(page, DEEP_LINK)
    expect(await page.evaluate(() => localStorage.getItem('watify.android-download'))).toBeNull()
    await context.close()
  })
}

test('a desktop browser is never redirected', async ({ page }) => {
  await mockApi(page.context())
  await page.goto(DEEP_LINK)
  await expectStays(page, DEEP_LINK)
})

test('a driven browser with a phone agent is never redirected', async ({ browser }) => {
  const context = await open(browser, PHONE, false)
  const page = await context.newPage()
  await page.goto(DEEP_LINK)
  await expectStays(page, DEEP_LINK)
  await context.close()
})
