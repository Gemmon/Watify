import { readFileSync } from 'node:fs'
import { expect, type APIRequestContext } from '@playwright/test'

/**
 * The API runs with MAIL_BACKEND=console and LOG_FORMAT=json, writing to API_LOG_FILE.
 * The console mailer logs every email with its links, so the test finds the
 * verification link there, the way a person would find it in their inbox.
 */
export function findLink(logFile: string, to: string, fragment: string): string | undefined {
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

export async function json<T>(response: Awaited<ReturnType<APIRequestContext['get']>>): Promise<T> {
  if (!response.ok()) {
    throw new Error(`${response.url()}: HTTP ${String(response.status())} ${await response.text()}`)
  }
  return (await response.json()) as T
}

export const TEST_PASSWORD = 'Player-Test-1!'

/** Register, confirm through the emailed link and log in; the refresh cookie lands in the page's context. */
export async function signUp(
  request: APIRequestContext,
  logFile: string,
  prefix = 'player',
): Promise<string> {
  return (await signUpAs(request, logFile, prefix)).token
}

/** Like `signUp`, and also returns the account's email address. */
export async function signUpAs(
  request: APIRequestContext,
  logFile: string,
  prefix = 'player',
): Promise<{ email: string; token: string }> {
  const email = `${prefix}-${String(Date.now())}-${String(Math.floor(Math.random() * 1e6))}@example.com`
  const terms = await json<{ version: string }>(await request.get('/api/auth/terms'))
  await json(
    await request.post('/api/auth/register', {
      data: {
        email,
        password: TEST_PASSWORD,
        display_name: 'Player Test',
        terms_version: terms.version,
      },
    }),
  )
  await expect
    .poll(() => findLink(logFile, email, '/verify-email?token='), { timeout: 20_000 })
    .toBeTruthy()
  const link = findLink(logFile, email, '/verify-email?token=') ?? ''
  const token = new URL(link).searchParams.get('token')
  const verified = await request.post('/api/auth/verify', { data: { token } })
  expect(verified.status(), 'email verification').toBe(204)
  const tokens = await json<{ access_token: string }>(
    await request.post('/api/auth/login', { data: { email, password: TEST_PASSWORD } }),
  )
  return { email, token: tokens.access_token }
}
