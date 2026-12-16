import { randomUUID } from 'node:crypto'
import { expect, test } from '@playwright/test'
import { findLink } from './helpers.ts'

test('register, verify through the emailed link, log in through the /api proxy', async ({
  page,
}) => {
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')

  const email = `smoke-${randomUUID()}@example.com`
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

  await page.getByRole('status').getByRole('link', { name: 'Log in', exact: true }).click()
  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password', { exact: true }).fill(password)
  const loginResponse = page.waitForResponse(
    (response) =>
      response.url().endsWith('/api/auth/login') && response.request().method() === 'POST',
  )
  await page.getByRole('button', { name: 'Log in' }).click()
  expect((await loginResponse).status()).toBe(200)
  await expect(page.getByRole('heading', { name: 'For you' })).toBeVisible()

  // Silent refresh on load: the in-memory token is gone after a reload, the cookie restores it.
  await page.reload()
  await expect(page.getByRole('heading', { name: 'For you' })).toBeVisible()

  await page.getByRole('button', { name: 'Log out' }).click()
  await expect(page.getByRole('heading', { name: 'Log in' })).toBeVisible()
  await page.reload()
  await expect(page.getByRole('link', { name: 'Create account' })).toBeVisible()
})
