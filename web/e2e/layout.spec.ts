import { expect, test, type Page } from '@playwright/test'

/**
 * The bars that stay on screen (D-065) never cover the focused element (WCAG 2.2, 2.4.11),
 * and the phone menu is in reach anywhere on the page. The API is mocked: this is layout only.
 */

const ROWS = 15

async function openHomeWithPlayer(page: Page) {
  const items = Array.from({ length: ROWS }, (_, index) => ({
    id: `00000000-0000-7000-8000-${String(index).padStart(12, '0')}`,
    owner_id: '00000000-0000-7000-8000-999999999999',
    title: `Track ${String(index + 1)}`,
    tags: [],
    visibility: 'public',
    status: 'published',
    duration_ms: 200_000,
    analysis: null,
    overrides: null,
    stats: { likes: 12_000, plays: 1_234, updated_at: null },
    effective: { genre: null, style: null, bpm: null },
    media: null,
  }))
  // By path, not a glob: the dev server also serves source files from /src/api/.
  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    (route) => {
      const path = new URL(route.request().url()).pathname
      return path === '/api/tracks'
        ? route.fulfill({ json: { items, next_cursor: null } })
        : route.fulfill({ status: 401, json: { title: 'Unauthorized', status: 401 } })
    },
  )
  await page.goto('/')
  const play = page.getByRole('button', { name: 'Play Track 1', exact: true })
  await play.focus()
  await play.press('Enter')
  await expect(page.getByTestId('now-playing')).toHaveText('Track 1')
}

/** The focused row lies between the bar at the top and the player. */
async function expectFocusClear(page: Page, topBar: string) {
  const focus = await page.locator(':focus').boundingBox()
  const top = await page.locator(topBar).boundingBox()
  const player = await page.getByRole('region', { name: 'Player' }).boundingBox()
  if (!focus || !top || !player) throw new Error('No focused element or no bar.')
  expect(focus.y).toBeGreaterThanOrEqual(top.y + top.height)
  expect(focus.y + focus.height).toBeLessThanOrEqual(player.y)
}

for (const { name, size, topBar } of [
  { name: 'desktop', size: { width: 1280, height: 800 }, topBar: 'header' },
  { name: 'phone', size: { width: 375, height: 740 }, topBar: 'div:has(> #side-menu)' },
]) {
  test(`focus stays clear of the fixed bars: ${name}`, async ({ page }) => {
    await page.setViewportSize(size)
    await openHomeWithPlayer(page)
    await page.locator('[data-row-link]').first().focus()
    for (const key of ['ArrowDown', 'ArrowUp']) {
      for (let row = 1; row < ROWS; row++) {
        await page.keyboard.press(key)
        await expectFocusClear(page, topBar)
      }
    }
  })
}

test('the phone menu opens from the bottom of a page', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 740 })
  await openHomeWithPlayer(page)
  const row = page.getByRole('listitem').filter({
    has: page.getByRole('link', { name: 'Track 1', exact: true }),
  })
  const counts = row.getByTestId('track-counts')
  await expect(counts.locator('[aria-hidden]')).toHaveText('1.2k plays · 12k likes')
  await expect(counts.locator('.sr-only')).toHaveText('1,234 plays, 12,000 likes')
  const rowBox = await row.boundingBox()
  const countBox = await counts.boundingBox()
  if (!rowBox || !countBox) throw new Error('The track row and counts must be visible.')
  expect(countBox.x + countBox.width).toBeLessThanOrEqual(rowBox.x + rowBox.width)
  await page.locator('[data-row-link]').last().focus()
  const open = page.getByRole('button', { name: 'Open menu' })
  await expect(open).toBeInViewport()
  await open.click()
  const browse = page
    .getByRole('navigation', { name: 'Main' })
    .getByRole('link', { name: 'Browse' })
  await expect(browse).toBeInViewport()
  await browse.click()
  await expect(page.getByRole('heading', { name: 'Browse', level: 1 })).toBeInViewport()
})
