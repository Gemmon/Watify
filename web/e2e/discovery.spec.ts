import { randomUUID } from 'node:crypto'
import { expect, test, type APIRequestContext } from '@playwright/test'
import { clickTrackWav, json, signUp } from './helpers.ts'

/**
 * The discovery journey (#33): a listener searches, narrows the results by tempo, opens
 * a track, sees More like this, likes it, adds it to a playlist, follows its uploader and
 * then finds the uploader's next upload on the home page's feed shelf.
 *
 * It needs what CI's web-e2e job starts: the API, the worker (ffmpeg and the analyzer) and
 * SeaweedFS. An uploader account puts tracks in through the API; the BPM is corrected with
 * the uploader's override (D-055) so the filter does not depend on the detector. The first
 * two tracks wait for their analysis because More like this reads their embeddings.
 */

interface Draft {
  track: { id: string }
  upload: { url: string; headers: Record<string, string> }
}

async function uploadTrack(
  request: APIRequestContext,
  token: string,
  title: string,
  detune: number,
): Promise<string> {
  const auth = { Authorization: `Bearer ${token}` }
  const draft = await json<Draft>(
    await request.post('/api/tracks', {
      headers: auth,
      data: { title, content_type: 'audio/wav' },
    }),
  )
  const put = await request.put(draft.upload.url, {
    headers: draft.upload.headers,
    data: clickTrackWav(detune),
  })
  expect(put.ok(), `PUT to storage: HTTP ${String(put.status())}`).toBe(true)
  const id = draft.track.id
  await json(await request.post(`/api/tracks/${id}/complete`, { headers: auth }))
  return id
}

async function publishWhenReady(request: APIRequestContext, token: string, id: string) {
  const auth = { Authorization: `Bearer ${token}` }
  await expect
    .poll(
      async () =>
        (await json<{ status: string }>(await request.get(`/api/tracks/${id}`, { headers: auth })))
          .status,
      { timeout: 120_000, intervals: [1_000] },
    )
    .toBe('ready')
  await json(await request.post(`/api/tracks/${id}/publish`, { headers: auth }))
}

async function setBpm(request: APIRequestContext, token: string, id: string, bpm: number) {
  await json(
    await request.put(`/api/tracks/${id}/overrides`, {
      headers: { Authorization: `Bearer ${token}` },
      data: { bpm },
    }),
  )
}

async function waitForAnalysis(request: APIRequestContext, token: string, id: string) {
  await expect
    .poll(
      async () =>
        (
          await json<{ analysis_status: string }>(
            await request.get(`/api/tracks/${id}`, {
              headers: { Authorization: `Bearer ${token}` },
            }),
          )
        ).analysis_status,
      { timeout: 180_000, intervals: [2_000] },
    )
    .toBe('done')
}

test('search, filter by BPM, open a track, like it, add it to a playlist, follow, see the feed', async ({
  page,
  playwright,
  baseURL,
}) => {
  test.setTimeout(480_000)
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')

  const stamp = randomUUID().replaceAll('-', '')
  const uploaderName = `Uploader ${stamp}`
  const word = `Neon${stamp}`
  const alpha = `${word} Alpha`
  const beta = `${word} Beta`
  const slow = `${word} Slow`
  const fresh = `${word} Fresh`
  const mix = `Mix ${stamp}`

  // The uploader, in a context of their own so the listener's session stays the page's.
  const uploader = await playwright.request.newContext({ baseURL: baseURL ?? '' })
  const uploaderToken = await signUp(uploader, logFile, 'uploader', uploaderName)
  const alphaId = await uploadTrack(uploader, uploaderToken, alpha, 1)
  const betaId = await uploadTrack(uploader, uploaderToken, beta, 1.02)
  const slowId = await uploadTrack(uploader, uploaderToken, slow, 1.04)
  for (const id of [alphaId, betaId, slowId]) await publishWhenReady(uploader, uploaderToken, id)
  await setBpm(uploader, uploaderToken, alphaId, 128)
  await setBpm(uploader, uploaderToken, betaId, 126)
  await setBpm(uploader, uploaderToken, slowId, 70)
  await waitForAnalysis(uploader, uploaderToken, alphaId)
  await waitForAnalysis(uploader, uploaderToken, betaId)

  // The listener signs up; the login left the refresh cookie in the page's context.
  await signUp(page.request, logFile, 'listener', `Listener ${stamp}`)
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Home', exact: true })).toBeVisible()
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Search' }).click()
  await expect(page.getByRole('heading', { name: 'Search', exact: true })).toBeVisible()

  // Search by words: all three tracks.
  await page.getByLabel('Search words').fill(word)
  await page.getByRole('button', { name: 'Search', exact: true }).click()
  const results = page.getByRole('list', { name: 'Search results' })
  await expect(results.getByRole('link', { name: alpha })).toBeVisible()
  await expect(results.getByRole('link', { name: beta })).toBeVisible()
  await expect(results.getByRole('link', { name: slow })).toBeVisible()

  // Narrow by tempo: the slow track drops out.
  // The filters are folded until asked for (D-066), and fold again over the results.
  await expect(page.getByLabel('Tempo', { exact: true })).toBeHidden()
  await page.getByRole('button', { name: 'Filters', exact: true }).click()
  // Not 120, where the slider rests: setting the value it has is no change.
  await page.getByRole('slider', { name: 'Tempo' }).fill('122')
  await expect(page.getByTestId('tempo-text')).toHaveText('122 BPM ±10')
  await page.getByRole('button', { name: 'Show results' }).click()
  await expect(page.getByLabel('Tempo', { exact: true })).toBeHidden()
  await expect(page.getByRole('button', { name: 'Remove filter: 112 to 132 BPM' })).toBeVisible()
  await expect(page).toHaveURL(/bpm_min=112/)
  await expect(results.getByRole('link', { name: slow })).toHaveCount(0)
  await expect(results.getByRole('link', { name: alpha })).toBeVisible()
  await expect(results.getByRole('link', { name: beta })).toBeVisible()

  // The result list takes the arrow keys.
  const alphaLink = results.getByRole('link', { name: alpha, exact: true })
  const betaLink = results.getByRole('link', { name: beta, exact: true })
  await alphaLink.focus()
  await page.keyboard.press('Home')
  const focused = page.locator(':focus')
  await expect(alphaLink.or(betaLink).and(focused)).toBeFocused()
  const next = (await alphaLink.and(focused).count()) === 1 ? betaLink : alphaLink
  await page.keyboard.press('ArrowDown')
  await expect(next).toBeFocused()

  // Open a track: More like this lists the uploader's other track.
  await alphaLink.click()
  await expect(page.getByRole('heading', { name: alpha, exact: true })).toBeVisible()
  await expect(page.getByTestId('track-bpm')).toHaveText('128')
  await expect(page.getByRole('heading', { name: 'More like this' })).toBeVisible()
  await expect(
    page.getByRole('list', { name: 'More like this' }).getByRole('link', { name: beta }),
  ).toBeVisible({ timeout: 30_000 })

  const counts = page.getByTestId('track-counts').first()
  await expect(counts).toContainText('0 plays')
  await expect(counts).toContainText('0 likes')
  await counts.locator('summary').press('Enter')
  await expect(counts.getByText('Counted once a day')).toBeVisible()

  // Like it, then check the search row when returning via history.
  const liked = page.waitForResponse(
    (response) =>
      response.url().endsWith(`/tracks/${alphaId}/like`) && response.request().method() === 'PUT',
  )
  await page.getByRole('button', { name: 'Like', exact: true }).click()
  await expect(counts).toContainText('1 like')
  expect((await liked).status()).toBe(204)
  await expect(page.getByRole('button', { name: 'Liked', exact: true })).toHaveAttribute(
    'aria-pressed',
    'true',
  )
  await page.goBack()
  await expect(
    results.getByRole('listitem').filter({ hasText: alpha }).getByTestId('track-counts'),
  ).toContainText('1 like')
  await results.getByRole('link', { name: alpha }).click()

  // Add it to a new playlist.
  await page.getByRole('button', { name: 'Add to playlist' }).click()
  const dialog = page.getByRole('dialog', { name: 'Add to a playlist' })
  await dialog.getByLabel('New playlist name').fill(mix)
  await dialog.getByRole('button', { name: 'Add', exact: true }).click()
  await expect(dialog.getByRole('status').filter({ hasText: `Added to ${mix}` })).toBeVisible()
  await dialog.getByRole('button', { name: 'Close', exact: true }).click()

  // Follow the uploader, from the track's menu.
  await page.getByRole('button', { name: 'Track options' }).click()
  await page.getByRole('menuitem', { name: /^Follow / }).click()
  await page.getByRole('button', { name: 'Track options' }).click()
  await expect(page.getByRole('menuitem', { name: /^Unfollow / })).toBeVisible()
  await page.keyboard.press('Escape')

  // Their next upload shows up on the home page's feed shelf.
  const freshId = await uploadTrack(uploader, uploaderToken, fresh, 1.06)
  await publishWhenReady(uploader, uploaderToken, freshId)
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Home' }).click()
  const feed = page.getByRole('region', { name: 'New from people you follow' })
  await expect(feed.getByRole('link', { name: fresh })).toBeVisible()

  // The library has the playlist with the track, and the like.
  await page
    .getByRole('navigation', { name: 'Main' })
    .getByRole('link', { name: 'Library' })
    .click()
  await page.getByRole('list', { name: 'Your playlists' }).getByRole('link', { name: mix }).click()
  await expect(page.getByRole('heading', { name: mix })).toBeVisible()
  await expect(
    page.getByRole('list', { name: 'Playlist tracks' }).getByRole('link', { name: alpha }),
  ).toBeVisible()
  await page.goto('/likes')
  const likedRow = page
    .getByRole('list', { name: 'Liked tracks' })
    .getByRole('listitem')
    .filter({ hasText: alpha })
  await expect(likedRow.getByTestId('track-counts')).toContainText('1 like')

  // The uploader's profile lists the uploads and the follower.
  await page.goto(`/search?q=${encodeURIComponent(uploaderName)}`)
  await page
    .getByRole('list', { name: 'People' })
    .getByRole('link', { name: uploaderName, exact: true })
    .click()
  await expect(page.getByRole('heading', { name: uploaderName })).toBeVisible()
  await expect(page.getByTestId('profile-counts')).toContainText('1 follower')
  await expect(
    page.getByRole('list', { name: 'Uploads' }).getByRole('link', { name: fresh }),
  ).toBeVisible()
  const alphaUpload = page
    .getByRole('list', { name: 'Uploads' })
    .getByRole('listitem')
    .filter({ hasText: alpha })
  await expect(alphaUpload.getByTestId('track-counts')).toContainText('1 like')
  await alphaUpload.getByRole('link', { name: alpha }).click()
  const unliked = page.waitForResponse(
    (response) =>
      response.url().endsWith(`/tracks/${alphaId}/like`) &&
      response.request().method() === 'DELETE',
  )
  await page.getByRole('button', { name: 'Liked', exact: true }).click()
  await expect(page.getByTestId('track-counts').first()).toContainText('0 likes')
  expect((await unliked).status()).toBe(204)
  await page.goto('/likes')
  await expect(page.getByText('No liked tracks yet.', { exact: false })).toBeVisible()
  await uploader.dispose()
})
