import { expect, test } from '@playwright/test'
import { clickTrackWav, signUp } from './helpers.ts'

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
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Upload' }).click()
  await expect(page.getByRole('heading', { name: 'Upload a track' })).toBeVisible()

  // A file that is not audio is turned away before anything is sent.
  await page.getByLabel('Choose audio file').setInputFiles({
    name: 'notes.txt',
    mimeType: 'text/plain',
    buffer: Buffer.from('not music'),
  })
  await expect(page.getByRole('alert')).toContainText('Choose an audio file')

  const title = `E2E Upload ${String(Date.now())}`
  await page.getByLabel('Choose audio file').setInputFiles({
    name: 'click-track.wav',
    mimeType: 'audio/wav',
    buffer: clickTrackWav(),
  })
  await expect(page.getByTestId('drop-zone')).toContainText('click-track.wav')
  await page.getByLabel('Title').fill(title)
  await page.getByLabel('Cover image (optional)').setInputFiles({
    name: 'cover.png',
    mimeType: 'image/png',
    buffer: COVER_PNG,
  })
  await page.getByRole('button', { name: 'Upload', exact: true }).click()

  // Progress is on screen and announced.
  await expect(page.getByRole('progressbar', { name: 'Upload progress' })).toBeVisible()
  await expect(page.getByRole('status').filter({ hasText: 'Uploading,' })).toBeAttached()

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
  await analysis.getByRole('textbox', { name: 'Style' }).fill('Bebop')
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
