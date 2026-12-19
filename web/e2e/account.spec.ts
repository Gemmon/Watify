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
  let authorEmail = ''
  const authorName = `Safety author ${stamp}`
  let reader = { email: '', token: '' }

  test.beforeAll(async ({ request }) => {
    const author = await signUpAs(request, logFile(), 'author', authorName)
    authorEmail = author.email
    authorToken = author.token
    trackId = await publishTrack(request, authorToken, `Safety ${stamp}`, 523)
    await postComment(request, authorToken, trackId, spam)
  })

  test('a reader reports a comment', async ({ page }) => {
    // Registrations are limited per IP and hour: the reader is reused by the later tests.
    reader = await signUpAs(page.request, logFile(), 'reader', `Safety reader ${stamp}`)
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
    await sent.getByRole('button', { name: 'Close', exact: true }).click()
    await expect(sent).toBeHidden()

    await page.goto('/settings')
    const reports = page.getByRole('list', { name: 'My reports' })
    await expect(reports).toContainText(spam)
    await expect(reports).toContainText('Open')
  })

  test('an admin moderates the report and manages accounts', async ({ browser, page }) => {
    const admin = await browser.newContext({
      baseURL: BASE_URL,
      viewport: { width: 390, height: 844 },
    })
    try {
      const adminPage = await admin.newPage()
      const { email } = await signUpAs(
        adminPage.request,
        logFile(),
        'admin',
        `Safety admin ${stamp}`,
      )
      promoteToAdmin(email)

      await adminPage.goto('/admin/moderation')
      await expect(
        adminPage.getByRole('heading', { name: 'Moderation', exact: true }),
      ).toBeVisible()
      const report = adminPage.getByRole('article', {
        name: `Report on comment: ${spam}`,
        exact: true,
      })
      await expect(report).toContainText('Spam')
      await expect(report).toContainText('Advertising in the comments')
      await report.getByRole('link', { name: 'Manage user' }).click()
      await expect(adminPage.getByRole('heading', { name: authorName })).toBeVisible()
      await adminPage.goto('/admin/moderation')

      await report.getByRole('button', { name: 'Remove comment' }).click()
      const confirm = adminPage.getByRole('dialog', { name: 'Confirm: Remove comment' })
      await expect(confirm).toBeVisible()
      // Nothing happens until the confirmation: the report is still in the queue.
      await expect(report).toBeVisible()
      await confirm.getByRole('button', { name: 'Confirm remove comment' }).click()
      await expect(report).toHaveCount(0)

      await adminPage.getByRole('link', { name: 'User directory' }).click()
      const search = adminPage.getByRole('searchbox', { name: 'Name or exact email' })
      await search.fill(authorName)
      await adminPage.getByRole('button', { name: 'Search', exact: true }).click()
      await expect(adminPage.getByRole('link', { name: authorName, exact: true })).toBeVisible()
      await search.fill(authorEmail)
      await adminPage.getByRole('button', { name: 'Search', exact: true }).click()
      const results = adminPage.getByRole('list', { name: 'Users' })
      await expect(results.getByRole('listitem')).toHaveCount(1)
      await expect(results).toContainText(authorEmail)
      expect(adminPage.url()).not.toContain(authorEmail)
      await results.getByRole('link', { name: authorName }).click()

      await adminPage.getByRole('button', { name: 'Suspend user' }).click()
      const suspension = adminPage.getByRole('dialog', { name: 'Confirm: Suspend user' })
      await expect(suspension.getByLabel('Days')).toHaveValue('7')
      const reason = '<b>Seven-day moderation notice</b>'
      await suspension.getByLabel('Reason shown at log in (optional)').fill(reason)
      await suspension.getByLabel('Note for the log (optional)').fill('Private moderator note')
      await suspension.getByRole('button', { name: 'Confirm suspend user' }).click()
      await expect(suspension).toBeHidden()
      await expect(adminPage.getByText('Suspended until', { exact: false })).toBeVisible()

      await page.goto('/login')
      await page.getByLabel('Email', { exact: true }).fill(authorEmail)
      await page.getByLabel('Password', { exact: true }).fill(TEST_PASSWORD)
      await page.getByRole('button', { name: 'Log in', exact: true }).click()
      const notice = page.getByRole('alert')
      await expect(notice).toContainText('Your account is suspended until')
      await expect(notice.locator('time')).toBeVisible()
      await expect(notice).toContainText(reason)
      await expect(notice.locator('b')).toHaveCount(0)
      await expect(notice).not.toContainText('Private moderator note')

      await adminPage.getByRole('button', { name: 'Restore account', exact: true }).click()
      await adminPage.getByRole('button', { name: 'Confirm restore account' }).click()
      await expect(
        adminPage.getByRole('button', { name: 'Restore account', exact: true }),
      ).toHaveCount(0)

      await adminPage.getByRole('link', { name: 'User directory' }).click()
      await search.fill(reader.email)
      await adminPage.getByRole('button', { name: 'Search', exact: true }).click()
      await results.getByRole('link', { name: `Safety reader ${stamp}` }).click()
      await adminPage.getByRole('button', { name: 'Promote to admin', exact: true }).click()
      await adminPage.getByRole('button', { name: 'Confirm promote to admin' }).click()
      await expect(
        adminPage.getByRole('button', { name: 'Demote to user', exact: true }),
      ).toBeVisible()

      await adminPage.getByRole('link', { name: 'User directory' }).click()
      await search.fill(email)
      await adminPage.getByRole('button', { name: 'Search', exact: true }).click()
      await results.getByRole('link', { name: `Safety admin ${stamp}` }).click()
      await expect(adminPage.getByRole('heading', { name: `Safety admin ${stamp}` })).toBeVisible()
      await expect(
        adminPage.getByRole('button', { name: 'Demote to user', exact: true }),
      ).toHaveCount(0)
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

    await page.goto('/settings')
    const reports = page.getByRole('list', { name: 'My reports' })
    await expect(reports).toContainText('Resolved · Action taken')
    await expect(reports).toContainText('Content unavailable')
    await expect(reports).not.toContainText(spam)
    const blockedUsers = page.getByRole('list', { name: 'Blocked users' })
    await expect(blockedUsers).toContainText(authorName)
    await blockedUsers.getByRole('button', { name: `Unblock ${authorName}` }).click()
    await expect(page.getByText('You haven’t blocked anyone.')).toBeVisible()
    await page.goto(`/tracks/${trackId}`)
    await expect(page.getByText(rude)).toBeVisible()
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
