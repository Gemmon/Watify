import { expect, test } from '@playwright/test'
import { readFileSync } from 'node:fs'

/**
 * The API runs with MAIL_BACKEND=console and LOG_FORMAT=json, writing to API_LOG_FILE.
 * The console mailer logs every email with its links, so the test finds the
 * verification link there, the way a person would find it in their inbox.
 */
function findLink(logFile: string, to: string, fragment: string): string | undefined {
  let text: string
  try {
    text = readFileSync(logFile, 'utf8')
  } catch {
    return undefined
  }
  for (const line of text.split('\n')) {
    if (!line.includes('"email"') || !line.includes(to)) continue
    try {
      const entry = JSON.parse(line) as { event?: string; to?: string; links?: string[] }
      if (entry.event !== 'email' || entry.to !== to) continue
      const link = entry.links?.find((candidate) => candidate.includes(fragment))
      if (link) return link
    } catch {
      // A log line that is not JSON (a traceback, a warning): not ours.
    }
  }
  return undefined
}

test('register, verify through the emailed link, log in through the /api proxy', async ({
  page,
}) => {
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')

  const email = `smoke-${String(Date.now())}@example.com`
  const password = 'Smoke-Test-1!'

  await page.goto('/register')
  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Display name').fill('Smoke Test')
  await page.getByLabel('Password', { exact: true }).fill(password)
  await expect(page.getByRole('list', { name: 'Password rules' })).toContainText('(met)')
  await page.getByLabel(/I accept the terms of use \(version/).check()
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page.getByRole('heading', { name: 'Check your email' })).toBeVisible()

  await expect
    .poll(() => findLink(logFile, email, '/verify-email?token='), { timeout: 20_000 })
    .toBeTruthy()
  const link = findLink(logFile, email, '/verify-email?token=')
  if (!link) throw new Error('verification link not found in the API log')
  await page.goto(link)
  await expect(page.getByText('Your email is confirmed.')).toBeVisible()

  await page.getByRole('link', { name: 'Log in', exact: true }).first().click()
  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password', { exact: true }).fill(password)
  const loginResponse = page.waitForResponse(
    (response) =>
      response.url().endsWith('/api/auth/login') && response.request().method() === 'POST',
  )
  await page.getByRole('button', { name: 'Log in' }).click()
  expect((await loginResponse).status()).toBe(200)
  await expect(page.getByText('You are signed in.')).toBeVisible()

  // Silent refresh on load: the in-memory token is gone after a reload, the cookie restores it.
  await page.reload()
  await expect(page.getByText('You are signed in.')).toBeVisible()

  await page.getByRole('button', { name: 'Log out' }).click()
  await expect(page.getByRole('heading', { name: 'Log in' })).toBeVisible()
  await page.reload()
  await expect(page.getByRole('link', { name: 'Create account' })).toBeVisible()
})
