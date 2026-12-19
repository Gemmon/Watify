import { randomUUID } from 'node:crypto'
import { expect, test } from '@playwright/test'
import { clickTrackWav, json, signUp } from './helpers.ts'

/**
 * The upload page (#32, #86): pick a file and a cover, fill in the title, watch the
 * progress, publish as soon as the worker has made the track playable (the analysis is a
 * job of its own after that, D-051, so it may not have run yet), then wait for the
 * analysis and read BPM, key and genre.
 *
 * It needs what CI's web-e2e job starts: the API, the worker with the analyzer models
 * and SeaweedFS. It also corrects the analysis (#23): the BPM double and half buttons, then
 * the genre and BPM form, and checks the track page shows the corrected values.
 */

/** A valid 1x1 PNG. */
const COVER_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
)

test('upload a track with a cover, publish it, then see it analysed', async ({ page }) => {
  test.setTimeout(240_000)
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')
  await signUp(page.request, logFile, 'upload')

  // Hold the storage PUTs a moment so the progress bar is on screen long enough to see.
  await page.route(
    (url) => url.port === '8333',
    async (route) => {
      if (route.request().method() === 'PUT') {
        await new Promise((resolve) => setTimeout(resolve, 1_500))
      }
      await route.continue()
    },
  )

  // The login above left the refresh cookie in this context: the page restores the session.
  await page.goto('/')
  await page
    .getByRole('navigation', { name: 'Main' })
    .getByRole('link', { name: 'Upload', exact: true })
    .click()
  await expect(page.getByRole('heading', { name: 'Upload a track' })).toBeVisible()

  // A file that is not audio is turned away before anything is sent.
  await page.getByLabel('Choose audio file').setInputFiles({
    name: 'notes.txt',
    mimeType: 'text/plain',
    buffer: Buffer.from('not music'),
  })
  await expect(page.getByRole('alert')).toContainText('Choose an audio file')

  const title = `E2E Upload ${String(Date.now())}`
  const draftRequest = page.waitForRequest(
    (request) => request.method() === 'POST' && request.url().endsWith('/api/tracks/multipart'),
  )
  const audioPut = page.waitForRequest(
    (request) =>
      request.method() === 'PUT' && new URL(request.url()).searchParams.has('partNumber'),
  )
  const wav = clickTrackWav()
  await page.getByLabel('Choose audio file').setInputFiles({
    name: 'click-track.wav',
    mimeType: 'audio/wav',
    buffer: wav,
  })
  await expect(page.getByTestId('drop-zone')).toContainText('click-track.wav')
  await page.getByLabel('Title').fill(title)
  await page.getByLabel('Cover image (optional)').setInputFiles({
    name: 'cover.png',
    mimeType: 'image/png',
    buffer: COVER_PNG,
  })
  await expect(page.getByRole('checkbox', { name: 'Publish when ready' })).toBeChecked()
  await page.getByRole('checkbox', { name: 'Publish when ready' }).uncheck()
  await page.getByRole('button', { name: 'Upload', exact: true }).click()

  // Progress is on the upload page and announced (D-095: no bar over the player).
  await expect(
    page.getByRole('progressbar', { name: 'Progress for click-track.wav' }),
  ).toBeVisible()
  await expect(page.getByRole('status').filter({ hasText: 'Sending audio…' })).toBeAttached()
  const draft = (await draftRequest).postDataJSON() as { content_type: string; size_bytes: number }
  expect(draft.content_type).toBe('audio/flac')
  expect(draft.size_bytes).toBeLessThan(wav.length)
  expect(await (await audioPut).headerValue('content-type')).toBe('audio/flac')

  // Then the worker transcodes it: the status line gives way to the result, with Publish.
  await expect(page.getByRole('heading', { name: title })).toBeVisible()
  const result = page.getByRole('region', { name: 'Upload result' })
  await expect(result).toBeVisible({ timeout: 120_000 })

  // Publish right away, without waiting for the analysis.
  await result.getByRole('button', { name: 'Publish' }).click()
  await expect(result.getByText('Published.')).toBeVisible()

  // The page keeps checking: the analysis results arrive on their own.
  const analysis = result.getByRole('region', { name: 'Analysis results' })
  await expect(analysis.getByTestId('result-bpm')).toContainText(/\d+/, { timeout: 120_000 })
  await expect(analysis.getByTestId('analysis-pending')).toBeHidden()
  await expect(analysis.getByTestId('result-key')).not.toContainText('Not detected')
  await expect(analysis.getByTestId('result-genre')).not.toBeEmpty()

  // Half or double time is a common mistake: the buttons correct it in one click.
  const shown = analysis.getByTestId('result-bpm')
  const detected = Number(/\d+(\.\d)?/.exec(await shown.innerText())?.[0])
  expect(detected).toBeGreaterThan(0)
  await analysis.getByRole('button', { name: 'Double BPM' }).click()
  await expect(shown).toContainText(new RegExp(`${String(detected * 2)}\\s*\\(corrected`))
  await analysis.getByRole('button', { name: 'Half BPM' }).click()
  await expect(shown).toContainText(new RegExp(`${String(detected)}\\s*\\(corrected`))

  // The form corrects genre, style and BPM; what is saved replaces the analysis on screen.
  await analysis.getByRole('combobox', { name: 'Genre' }).selectOption('Jazz')
  await analysis.getByRole('combobox', { name: 'Style' }).selectOption('own')
  await analysis.getByRole('combobox', { name: 'My own style' }).fill('Bebop')
  await analysis.getByRole('spinbutton', { name: 'BPM' }).fill('90')
  await analysis.getByRole('button', { name: 'Save corrections' }).click()
  await expect(analysis.getByTestId('result-genre')).toHaveText('Jazz')
  await expect(analysis.getByTestId('result-style')).toHaveText('Bebop')
  await expect(shown).toContainText(/90\s*\(corrected/)

  await result.getByRole('link', { name: 'Go to the track page' }).click()
  await expect(page.getByRole('heading', { name: title })).toBeVisible()
  await expect(
    page.getByRole('main').getByRole('button', { name: 'Play', exact: true }),
  ).toBeVisible()
  await expect(page.getByTestId('track-bpm')).toHaveText('90')
  await expect(page.getByTestId('track-genre')).toHaveText('Jazz / Bebop')
})

test('sending starts at file pick and publishing survives navigation', async ({
  page,
}, testInfo) => {
  test.setTimeout(120_000)
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')
  await signUp(page.request, logFile, 'upload-away')
  const hold = gate()
  const started = gate()
  await page.route(
    (url) => url.port === '8333',
    async (route) => {
      if (route.request().method() === 'PUT') {
        started.resolve()
        await hold.promise
      }
      await route.continue()
    },
  )
  await page.goto('/upload')
  await page.getByLabel('Choose audio file').setInputFiles({
    name: `Away ${randomUUID()}.wav`,
    mimeType: 'audio/wav',
    buffer: clickTrackWav(),
  })
  await started.promise
  await page.getByLabel('Tags (optional)').fill('x'.repeat(41))
  await page.getByRole('button', { name: 'Upload', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('40 characters or fewer per tag')
  await page.getByLabel('Tags (optional)').fill('test')
  await page.getByRole('button', { name: 'Upload', exact: true }).click()
  const menu = page.getByRole('navigation', { name: 'Main' })
  await menu.getByRole('link', { name: 'Browse' }).click()
  // No bar over the player (D-095): the Upload entry, or on a phone the menu button, is ringed.
  for (const viewport of [
    { width: 1280, height: 800 },
    { width: 390, height: 844 },
  ]) {
    await page.setViewportSize(viewport)
    const hint =
      viewport.width < 768
        ? page.getByRole('button', { name: 'Open menu' })
        : menu.getByRole('link', { name: 'Upload', exact: true })
    for (const colorScheme of ['light', 'dark'] as const) {
      await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' })
      await expect(hint).toBeInViewport()
      await page.screenshot({
        path: testInfo.outputPath(`upload-${String(viewport.width)}-${colorScheme}.png`),
      })
    }
  }
  hold.resolve()
  await page.setViewportSize({ width: 1280, height: 800 })
  await menu.getByRole('link', { name: 'Upload', exact: true }).click()
  await expect(
    page.getByRole('region', { name: 'Upload result' }).getByText('Published.'),
  ).toBeVisible({ timeout: 90_000 })
})

/** #114: one batch, with one file more than the quota allows. */
test('several files share details, publish after leaving, and respect the quota', async ({
  page,
}) => {
  test.setTimeout(240_000)
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')
  const token = await signUp(page.request, logFile, 'upload-batch')
  const resetsAt = new Date(Date.now() + 3_600_000).toISOString()
  await page.route('**/api/me/upload-quota', (route) =>
    route.fulfill({ json: { limit: 20, used: 17, remaining: 3, resets_at: resetsAt } }),
  )

  const id = randomUUID()
  const [one, two, three, over] = [`One ${id}`, `Two ${id}`, `Three ${id}`, `Over ${id}`]
  const names = [one, two, three, over]
  const edited = `Edited ${id}`
  await page.goto('/upload')
  await expect(page.getByText('3 uploads left today')).toBeVisible()
  await page.getByLabel('Choose audio file').setInputFiles(
    names.map((name) => ({
      name: `${name}.wav`,
      mimeType: 'audio/wav',
      buffer: clickTrackWav(),
    })),
  )

  const files = page.getByRole('list', { name: 'Selected audio files' })
  const refused = files.getByRole('listitem', { name: `${over}.wav` })
  await expect(refused.getByRole('alert')).toContainText('Upload quota reached. A slot opens at')
  await expect(page.getByText('0 uploads left today')).toBeVisible()
  await files.getByLabel(`Title for ${two}.wav`).fill(edited)
  await page.getByLabel('Tags (optional)').fill('batch, shared')
  await page.getByRole('button', { name: 'Upload', exact: true }).click()
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Browse' }).click()
  await expect(page).toHaveURL(/\/browse$/)

  await page
    .getByRole('navigation', { name: 'Main' })
    .getByRole('link', { name: 'My uploads' })
    .click()
  const uploaded = page.getByRole('list', { name: 'Uploaded tracks' })
  for (const title of [one, edited, three]) {
    const row = uploaded
      .getByRole('listitem')
      .filter({ has: page.getByRole('link', { name: title, exact: true }) })
    await expect(row.getByText('Published', { exact: true })).toBeVisible({ timeout: 120_000 })
  }

  const mine = await json<{ items: { title: string; tags: string[] }[] }>(
    await page.request.get('/api/me/tracks', { headers: { Authorization: `Bearer ${token}` } }),
  )
  expect(mine.items.map(({ title }) => title).sort()).toEqual([edited, one, three].sort())
  for (const { tags } of mine.items) expect(tags).toEqual(['batch', 'shared'])
})

function gate() {
  let open!: () => void
  const promise = new Promise<void>((resolve) => {
    open = resolve
  })
  return { promise, resolve: open }
}

test('reopening resumes the same draft with only the missing part', async ({ context, page }) => {
  test.setTimeout(150_000)
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')
  await signUp(page.request, logFile, 'upload-resume')

  const second = gate()
  const held = gate()
  const interrupted = gate()
  await page.route(
    (url) => url.searchParams.get('partNumber') === '2',
    async (route) => {
      second.resolve()
      await held.promise
      await route.abort()
      interrupted.resolve()
    },
  )
  const draftResponse = page.waitForResponse(
    (response) =>
      response.url().endsWith('/api/tracks/multipart') && response.request().method() === 'POST',
  )
  await page.goto('/upload')
  await page.getByLabel('Choose audio file').setInputFiles({
    name: `Resumed ${randomUUID()}.wav`,
    mimeType: 'audio/wav',
    buffer: twoPartWav(),
  })
  const draft = (await (await draftResponse).json()) as { track: { id: string } }
  await second.promise
  const saved = page.waitForResponse(
    (response) =>
      response.url().endsWith(draft.track.id) && response.request().method() === 'PATCH',
  )
  await page.getByRole('button', { name: 'Upload', exact: true }).click()
  expect((await saved).ok()).toBe(true)
  expect(await savedCount(page)).toBe(1)

  // A second tab sees the entry but the first tab still owns the draft lock.
  const secondTab = await context.newPage()
  const skipped: string[] = []
  secondTab.on('request', (request) => {
    if (request.url().endsWith('/upload-parts')) skipped.push(request.url())
  })
  await secondTab.goto('/upload')
  await expect(secondTab.getByRole('heading', { name: 'Upload a track' })).toBeVisible()
  expect(skipped).toEqual([])
  await secondTab.close()

  // Abort before closing so Chromium cannot release an intercepted PUT during teardown.
  held.resolve()
  await interrupted.promise
  await page.close()

  const reopened = await context.newPage()
  const sent: string[] = []
  reopened.on('request', (request) => {
    const part = new URL(request.url()).searchParams.get('partNumber')
    if (part && request.method() === 'PUT') sent.push(part)
  })
  const listing = reopened.waitForResponse((response) =>
    response.url().endsWith(`/tracks/${draft.track.id}/upload-parts`),
  )
  const resumedPart = reopened.waitForRequest(
    (request) =>
      request.method() === 'PUT' && new URL(request.url()).searchParams.get('partNumber') === '2',
  )
  await reopened.goto('/upload')
  expect(await (await listing).json()).toMatchObject({
    arrived: [1],
    missing: [{ part_number: 2 }],
  })
  const result = reopened.getByRole('region', { name: 'Upload result' })
  await expect(result.getByText('Published.')).toBeVisible({ timeout: 90_000 })
  await expect(result.getByRole('link', { name: 'Go to the track page' })).toHaveAttribute(
    'href',
    '/tracks/' + draft.track.id,
  )
  expect(sent).toEqual(['2'])
  expect(await (await resumedPart).headerValue('content-type')).toBe('audio/flac')
  expect(await savedCount(reopened)).toBe(0)
})

test('signing out stops transfer and clears the local copy', async ({ page }) => {
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')
  await signUp(page.request, logFile, 'upload-signout')
  const started = gate()
  const hold = gate()
  await page.route(
    (url) => url.searchParams.has('partNumber'),
    async (route) => {
      if (route.request().method() === 'PUT') {
        started.resolve()
        await hold.promise
      }
      await route.continue().catch(() => undefined)
    },
  )
  await page.goto('/upload')
  await page.getByLabel('Choose audio file').setInputFiles({
    name: `Signout ${randomUUID()}.wav`,
    mimeType: 'audio/wav',
    buffer: clickTrackWav(),
  })
  await started.promise
  expect(await savedCount(page)).toBe(1)
  await page.getByRole('button', { name: /log out/i }).click()
  await expect(page.getByRole('progressbar')).toHaveCount(0)
  await expect.poll(() => savedCount(page)).toBe(0)
  hold.resolve()
})

function twoPartWav() {
  // Full-width, deterministic 24-bit PCM noise still needs two 8 MiB parts after encoding.
  const wav = Buffer.alloc(44 + 48_000 * 3 * 2 * 31)
  wav.write('RIFF', 0)
  wav.writeUInt32LE(wav.length - 8, 4)
  wav.write('WAVEfmt ', 8)
  wav.writeUInt32LE(16, 16)
  wav.writeUInt16LE(1, 20)
  wav.writeUInt16LE(2, 22)
  wav.writeUInt32LE(48_000, 24)
  wav.writeUInt32LE(48_000 * 6, 28)
  wav.writeUInt16LE(6, 32)
  wav.writeUInt16LE(24, 34)
  wav.write('data', 36)
  wav.writeUInt32LE(wav.length - 44, 40)
  let state = 0x1afaae09
  for (let offset = 44; offset < wav.length; offset += 3) {
    state ^= state << 13
    state ^= state >>> 17
    state ^= state << 5
    wav.writeUIntLE(state & 0xffffff, offset, 3)
  }
  return wav
}

async function savedCount(page: import('@playwright/test').Page) {
  const session = await page.context().newCDPSession(page)
  try {
    const { entriesCount } = await session.send('IndexedDB.getMetadata', {
      securityOrigin: new URL(page.url()).origin,
      databaseName: 'watify-uploads',
      objectStoreName: 'uploads',
    })
    return entriesCount
  } finally {
    await session.detach()
  }
}
