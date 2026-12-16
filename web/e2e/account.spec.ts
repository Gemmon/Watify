import { randomUUID } from 'node:crypto'
import { expect, test } from '@playwright/test'
import { bearer, postComment, promoteToAdmin, publishTrack } from './fixtures.ts'
import { json, signUpAs, TEST_PASSWORD } from './helpers.ts'

/**
 * The account, safety and admin screens (#34): changing the password, reporting a comment,
 * an admin removing it from the moderation queue, blocking a user, and deleting an account
 * from the settings page and from the public deletion page.
 *
 * It needs what CI's web-e2e job starts: the API, the worker (ffmpeg) and SeaweedFS, and
 * `uv` plus `DATABASE_URL` to promote the admin from the command line.
 */

const BASE_URL = 'http://localhost:5173'
const NEW_PASSWORD = 'Changed-Pass-2!'

function logFile(): string {
  const file = process.env.API_LOG_FILE
  if (!file) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')
  return file
}

test('change the password in settings', async ({ page }) => {
  const { email } = await signUpAs(page.request, logFile(), 'password')
  await page.goto('/settings')
  await expect(page.getByRole('heading', { name: 'Settings' })).toBeVisible()

  const form = page.getByRole('form', { name: 'Change password' })
  await form.getByLabel('Current password', { exact: true }).fill(TEST_PASSWORD)
  await form.getByLabel('New password', { exact: true }).fill(NEW_PASSWORD)
  await expect(form.getByRole('list', { name: 'Password rules' })).toContainText('(met)')
  await form.getByRole('button', { name: 'Change password' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Password changed' })).toBeVisible()

  const oldLogin = await page.request.post('/api/auth/login', {
    data: { email, password: TEST_PASSWORD },
  })
  expect(oldLogin.status(), 'the old password no longer works').toBe(401)
  const newLogin = await page.request.post('/api/auth/login', {
    data: { email, password: NEW_PASSWORD },
  })
  expect(newLogin.status(), 'the new password works').toBe(200)
})

test.describe('report, moderate and block', () => {
  test.describe.configure({ mode: 'serial' })
  test.setTimeout(240_000)

  const stamp = randomUUID()
  const spam = `Buy my mixtape ${stamp}`
  let trackId = ''
  let authorToken = ''
  let reader = { email: '', token: '' }

  test.beforeAll(async ({ request }) => {
    const author = await signUpAs(request, logFile(), 'author')
    authorToken = author.token
    trackId = await publishTrack(request, authorToken, `Safety ${stamp}`, 523)
    await postComment(request, authorToken, trackId, spam)
  })

  test('a reader reports a comment', async ({ page }) => {
    // Registrations are limited per IP and hour: the reader is reused by the later tests.
    reader = await signUpAs(page.request, logFile(), 'reader')
    await page.goto(`/tracks/${trackId}`)
    const comment = page.getByRole('article', { name: /^Comment by/ }).filter({ hasText: spam })
    await expect(comment).toBeVisible()
    await comment.getByRole('button', { name: 'Report', exact: true }).click()

    const dialog = page.getByRole('dialog', { name: 'Report this comment' })
    await expect(dialog).toBeVisible()
    await dialog.getByLabel('Why are you reporting it?').selectOption('spam')
    await dialog.getByLabel('Details (optional)').fill('Advertising in the comments')
    await dialog.getByRole('button', { name: 'Send report' }).click()
    const sent = page.getByRole('dialog', { name: 'Report sent' })
    await expect(sent.getByRole('status')).toContainText('A moderator will look')
    await sent.getByRole('button', { name: 'Close' }).click()
    await expect(sent).toBeHidden()
  })

  test('an admin removes the reported comment from the queue', async ({ browser, page }) => {
    const admin = await browser.newContext({ baseURL: BASE_URL })
    try {
      const adminPage = await admin.newPage()
      const { email } = await signUpAs(adminPage.request, logFile(), 'admin')
      promoteToAdmin(email)

      await adminPage.goto('/admin/moderation')
      await expect(
        adminPage.getByRole('heading', { name: 'Moderation', exact: true }),
      ).toBeVisible()
      const report = adminPage.getByRole('article', {
        name: `Report on comment: ${spam}`,
        exact: true,
      })
      await expect(report).toContainText('spam')
      await expect(report).toContainText('Advertising in the comments')

      await report.getByRole('button', { name: 'Remove comment' }).click()
      const confirm = adminPage.getByRole('dialog', { name: 'Confirm: Remove comment' })
      await expect(confirm).toBeVisible()
      // Nothing happens until the confirmation: the report is still in the queue.
      await expect(report).toBeVisible()
      await confirm.getByRole('button', { name: 'Confirm remove comment' }).click()
      await expect(report).toHaveCount(0)
    } finally {
      await admin.close()
    }

    // The comment is gone for readers.
    const comments = await json<{ items: unknown[] }>(
      await page.request.get(`/api/tracks/${trackId}/comments`, { headers: bearer(reader.token) }),
    )
    expect(comments.items).toHaveLength(0)
  })

  test('a reader blocks the author', async ({ page }) => {
    const rude = `Rude comment ${stamp}`
    await postComment(page.request, authorToken, trackId, rude)
    await json(
      await page.request.post('/api/auth/login', {
        data: { email: reader.email, password: TEST_PASSWORD },
      }),
    )
    await page.goto(`/tracks/${trackId}`)
    const comment = page.getByRole('article', { name: /^Comment by/ }).filter({ hasText: rude })
    await expect(comment).toBeVisible()
    await comment.getByRole('button', { name: /^Block / }).click()

    const dialog = page.getByRole('dialog', { name: /^Block .*\?$/ })
    await expect(dialog).toBeVisible()
    await dialog.getByRole('button', { name: 'Block', exact: true }).click()
    await expect(page.getByText(rude)).toHaveCount(0)
    // Blocking hides the author's track too, so the whole page goes.

    const blocks = await json<{ items: unknown[] }>(
      await page.request.get('/api/me/blocks', { headers: bearer(reader.token) }),
    )
    expect(blocks.items).toHaveLength(1)
  })
})

test('delete an account from settings', async ({ page }) => {
  const { email } = await signUpAs(page.request, logFile(), 'delete-settings')
  await page.goto('/settings')
  await page.getByRole('button', { name: 'Delete account' }).click()

  const dialog = page.getByRole('dialog', { name: 'Delete your account?' })
  await expect(dialog).toBeVisible()
  await dialog.getByLabel('Your password').fill('Not-The-Password-1!')
  await dialog.getByRole('button', { name: 'Delete my account' }).click()
  await expect(dialog.getByRole('alert')).toBeVisible()

  await dialog.getByLabel('Your password').fill(TEST_PASSWORD)
  await dialog.getByRole('button', { name: 'Delete my account' }).click()
  await expect(page).toHaveURL(/\/account-deletion/)
  await expect(
    page.getByRole('status').filter({ hasText: 'Your account was deleted' }),
  ).toBeVisible()

  const login = await page.request.post('/api/auth/login', {
    data: { email, password: TEST_PASSWORD },
  })
  expect(login.ok(), 'the deleted account cannot sign in').toBe(false)
})

test('delete an account from the public deletion page', async ({ browser, page }) => {
  // Anyone can read the page; signed out it asks to log in first.
  const visitor = await browser.newContext({ baseURL: BASE_URL })
  try {
    const visitorPage = await visitor.newPage()
    await visitorPage.goto('/account-deletion')
    await expect(
      visitorPage.getByRole('heading', { name: 'Delete your Watify account' }),
    ).toBeVisible()
    await expect(visitorPage.getByRole('heading', { name: 'What is deleted' })).toBeVisible()
    await expect(visitorPage.getByRole('heading', { name: 'What is kept, and why' })).toBeVisible()
    await expect(visitorPage.getByRole('main').getByRole('link', { name: 'Log in' })).toBeVisible()
    await expect(visitorPage.getByRole('button', { name: 'Delete account' })).toHaveCount(0)
  } finally {
    await visitor.close()
  }

  const { email } = await signUpAs(page.request, logFile(), 'delete-public')
  await page.goto('/account-deletion')
  await page.getByRole('button', { name: 'Delete account' }).click()
  const dialog = page.getByRole('dialog', { name: 'Delete your account?' })
  await dialog.getByLabel('Your password').fill(TEST_PASSWORD)
  await dialog.getByRole('button', { name: 'Delete my account' }).click()
  await expect(
    page.getByRole('status').filter({ hasText: 'Your account was deleted' }),
  ).toBeVisible()

  const login = await page.request.post('/api/auth/login', {
    data: { email, password: TEST_PASSWORD },
  })
  expect(login.ok(), 'the deleted account cannot sign in').toBe(false)
})
