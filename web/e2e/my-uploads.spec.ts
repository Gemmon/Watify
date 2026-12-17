import { randomUUID } from 'node:crypto'
import { expect, test } from '@playwright/test'
import { clickTrackWav, signUp } from './helpers.ts'

test('publish from My uploads after leaving the upload form', async ({ page }) => {
  test.setTimeout(120_000)
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')
  await signUp(page.request, logFile, 'my-uploads')
  const title = `Manual publish ${randomUUID()}`
  let release!: () => void
  const hold = new Promise<void>((resolve) => {
    release = resolve
  })

  await page.route(
    (url) => url.port === '8333',
    async (route) => {
      if (route.request().method() === 'PUT') await hold
      await route.continue()
    },
  )
  try {
    await page.goto('/upload')
    await page.getByLabel('Choose audio file').setInputFiles({
      name: `${title}.wav`,
      mimeType: 'audio/wav',
      buffer: clickTrackWav(),
    })
    await page.getByLabel('Title').fill(title)
    await page.getByRole('checkbox', { name: 'Publish when ready' }).uncheck()
    await page.getByRole('button', { name: 'Upload', exact: true }).click()
    await page
      .getByRole('navigation', { name: 'Main' })
      .getByRole('link', { name: 'Browse' })
      .click()
    await expect(page).toHaveURL(/\/browse$/)
    const indicator = page.getByRole('complementary', { name: 'Track upload' })
    await indicator.getByRole('link', { name: 'My uploads' }).click()
    await expect(page.getByRole('heading', { name: 'My uploads' })).toBeVisible()
    await expect(
      page.getByRole('listitem').filter({ hasText: title }).getByText('Sending audio…'),
    ).toBeVisible()
  } finally {
    release()
  }

  const row = page
    .getByRole('list', { name: 'Uploaded tracks' })
    .getByRole('listitem')
    .filter({
      has: page.getByRole('link', { name: title, exact: true }),
    })
  const publish = row.getByRole('button', { name: 'Publish', exact: true })
  await expect(publish).toBeVisible({ timeout: 90_000 })
  await publish.click()
  await expect(row.getByText('Published', { exact: true })).toBeVisible()
})

test('the owner can edit a title from My uploads and the track page', async ({ page }) => {
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')
  const token = await signUp(page.request, logFile, 'edit-upload')
  const title = `Edit track ${randomUUID()}`
  const created = await page.request.post('/api/tracks', {
    headers: { Authorization: `Bearer ${token}` },
    data: { title, content_type: 'audio/wav', details_pending: true },
  })
  expect(created.status()).toBe(201)

  await page.goto('/library')
  await page.getByRole('main').getByRole('link', { name: 'My uploads' }).click()
  const list = page.getByRole('list', { name: 'Uploaded tracks' })
  const row = list
    .getByRole('listitem')
    .filter({ has: page.getByRole('link', { name: title, exact: true }) })
  await row.getByRole('button', { name: 'Edit', exact: true }).click()
  const form = page.getByRole('dialog', { name: 'Edit track' })
  await expect(form.getByLabel('Title')).toHaveValue(title)
  const renamed = `${title} from uploads`
  await form.getByLabel('Title').fill(renamed)
  await form.getByRole('button', { name: 'Save changes' }).click()
  await list.getByRole('link', { name: renamed, exact: true }).click()
  await expect(page.getByRole('heading', { name: renamed })).toBeVisible()

  await page.getByRole('button', { name: 'Track options' }).click()
  await page.getByRole('menuitem', { name: 'Edit', exact: true }).click()
  const finalTitle = `${title} from track page`
  await form.getByLabel('Title').fill(finalTitle)
  await form.getByRole('button', { name: 'Save changes' }).click()
  await expect(page.getByRole('heading', { name: finalTitle })).toBeVisible()
  await page.reload()
  await expect(page.getByRole('heading', { name: finalTitle })).toBeVisible()
})
