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
  displayName = 'Player Test',
): Promise<string> {
  return (await signUpAs(request, logFile, prefix, displayName)).token
}

/** Like `signUp`, and also returns the account's email address. */
export async function signUpAs(
  request: APIRequestContext,
  logFile: string,
  prefix = 'player',
  displayName = 'Player Test',
): Promise<{ email: string; token: string }> {
  const email = `${prefix}-${String(Date.now())}-${String(Math.floor(Math.random() * 1e6))}@example.com`
  const terms = await json<{ version: string }>(await request.get('/api/auth/terms'))
  await json(
    await request.post('/api/auth/register', {
      data: {
        email,
        password: TEST_PASSWORD,
        display_name: displayName,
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

const SAMPLE_RATE = 22050
const SECONDS = 40
const BPM = 120

/**
 * A mono 16-bit WAV with a steady click every beat (a short burst of a low and a high
 * tone) over a quiet chord, so the tempo and key detectors have something to find.
 */
export function clickTrackWav(detune = 1): Buffer {
  const samples = SAMPLE_RATE * SECONDS
  const wav = Buffer.alloc(44 + samples * 2)
  wav.write('RIFF', 0)
  wav.writeUInt32LE(36 + samples * 2, 4)
  wav.write('WAVE', 8)
  wav.write('fmt ', 12)
  wav.writeUInt32LE(16, 16)
  wav.writeUInt16LE(1, 20) // PCM
  wav.writeUInt16LE(1, 22) // mono
  wav.writeUInt32LE(SAMPLE_RATE, 24)
  wav.writeUInt32LE(SAMPLE_RATE * 2, 28)
  wav.writeUInt16LE(2, 32)
  wav.writeUInt16LE(16, 34)
  wav.write('data', 36)
  wav.writeUInt32LE(samples * 2, 40)
  const beat = (60 / BPM) * SAMPLE_RATE
  const chord = [220, 277.18, 329.63].map((hz) => hz * detune) // A major, moved by `detune`
  for (let i = 0; i < samples; i++) {
    const t = i / SAMPLE_RATE
    const sinceBeat = (i % beat) / SAMPLE_RATE
    const click =
      Math.exp(-sinceBeat * 60) *
      (Math.sin(2 * Math.PI * 90 * sinceBeat) + 0.6 * Math.sin(2 * Math.PI * 1800 * sinceBeat))
    const pad = chord.reduce((sum, hz) => sum + Math.sin(2 * Math.PI * hz * t), 0) / 3
    const value = 0.7 * click + 0.15 * pad
    wav.writeInt16LE(Math.round(Math.max(-1, Math.min(1, value)) * 20000), 44 + i * 2)
  }
  return wav
}
