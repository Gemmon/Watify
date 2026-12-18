import { randomUUID } from 'node:crypto'
import { expect, test, type APIRequestContext } from '@playwright/test'
import { bearer, publishTrack } from './fixtures.ts'
import { json, signUp } from './helpers.ts'

/**
 * Listening history (#112, D-069): a guest is sent to log in, a new listener sees the empty
 * state, and after a few listen starts the page shows one entry per run of starts of the
 * same track, newest first, each with the time it was played.
 *
 * It needs what CI's web-e2e job starts: the API, the worker (ffmpeg) and SeaweedFS. The
 * starts are sent to the API the way the player sends them, so no audio has to play.
 */

async function start(
  request: APIRequestContext,
  token: string,
  trackId: string,
  at: Date,
): Promise<void> {
  const result = await json<{ accepted: number }>(
    await request.post('/api/listens', {
      headers: bearer(token),
      data: {
        events: [
          {
            client_event_id: randomUUID(),
            track_id: trackId,
            event: 'start',
            position_ms: 0,
            source: 'search',
            occurred_at: at.toISOString(),
          },
        ],
      },
    }),
  )
  expect(result.accepted).toBe(1)
}

test('history shows one entry per run of starts, newest first, with the time played', async ({
  page,
  request,
}) => {
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')
  const stamp = String(Date.now())

  // A guest is sent to log in.
  await page.goto('/history')
  await expect(page).toHaveURL(/\/login/)

  const uploaderToken = await signUp(request, logFile, 'uploader', `Uploader ${stamp}`)
  const first = `History first ${stamp}`
  const second = `History second ${stamp}`
  const firstId = await publishTrack(request, uploaderToken, first, 330)
  const secondId = await publishTrack(request, uploaderToken, second, 440)

  // The listener signs up; the login left the refresh cookie in the page's context.
  const listenerToken = await signUp(page.request, logFile, 'listener', `Listener ${stamp}`)
  await page.goto('/history')
  await expect(page.getByRole('heading', { name: 'Listening history' })).toBeVisible()
  await expect(page.getByText('Nothing here yet.', { exact: false })).toBeVisible()

  // The first track twice in a row (pause and resume), then the second one.
  const now = Date.now()
  await start(page.request, listenerToken, firstId, new Date(now - 3_000))
  await start(page.request, listenerToken, firstId, new Date(now - 2_000))
  await start(page.request, listenerToken, secondId, new Date(now - 1_000))

  // Reach it from the side menu, the way a listener does.
  await page.goto('/')
  await page
    .getByRole('navigation', { name: 'Main' })
    .getByRole('link', { name: 'History' })
    .click()
  await expect(page.getByRole('heading', { name: 'Listening history' })).toBeVisible()

  const day = page.getByRole('list', { name: /^Played: / }).first()
  const rows = day.getByRole('listitem')
  await expect(rows).toHaveCount(2)
  await expect(rows.nth(0)).toContainText(second)
  await expect(rows.nth(1)).toContainText(first)
  await expect(day.locator('time')).toHaveCount(2)
})
