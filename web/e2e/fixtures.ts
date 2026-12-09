import { spawnSync } from 'node:child_process'
import { expect, type APIRequestContext } from '@playwright/test'
import { json } from './helpers.ts'

const SAMPLE_RATE = 8000
const SECONDS = 40

/** A mono 16-bit WAV: a tone at `hz` that swells twice a second (distinct tones never count as duplicates). */
function toneWav(hz: number): Buffer {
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
  for (let i = 0; i < samples; i++) {
    const t = i / SAMPLE_RATE
    const swell = 0.6 + 0.4 * Math.sin(2 * Math.PI * 3 * t)
    wav.writeInt16LE(Math.round(12000 * swell * Math.sin(2 * Math.PI * hz * t)), 44 + i * 2)
  }
  return wav
}

export function bearer(token: string): { Authorization: string } {
  return { Authorization: `Bearer ${token}` }
}

interface Draft {
  track: { id: string }
  upload: { url: string; headers: Record<string, string> }
}

/** Upload through the API, wait for the worker to make it playable and publish it. */
export async function publishTrack(
  request: APIRequestContext,
  token: string,
  title: string,
  hz: number,
): Promise<string> {
  const auth = bearer(token)
  const draft = await json<Draft>(
    await request.post('/api/tracks', {
      headers: auth,
      data: { title, content_type: 'audio/wav' },
    }),
  )
  const put = await request.put(draft.upload.url, {
    headers: draft.upload.headers,
    data: toneWav(hz),
  })
  expect(put.ok(), `PUT to storage: HTTP ${String(put.status())}`).toBe(true)
  const id = draft.track.id
  await json(await request.post(`/api/tracks/${id}/complete`, { headers: auth }))
  await expect
    .poll(
      async () =>
        (await json<{ status: string }>(await request.get(`/api/tracks/${id}`, { headers: auth })))
          .status,
      { timeout: 90_000, intervals: [1_000] },
    )
    .toBe('ready')
  await json(await request.post(`/api/tracks/${id}/publish`, { headers: auth }))
  return id
}

export async function postComment(
  request: APIRequestContext,
  token: string,
  trackId: string,
  body: string,
): Promise<void> {
  await json(
    await request.post(`/api/tracks/${trackId}/comments`, {
      headers: bearer(token),
      data: { body },
    }),
  )
}

/**
 * Make an account an admin the only way there is (D-043): the command line, against the
 * database CI's API uses (`DATABASE_URL`). The API reads the role on every request, so the
 * account's session needs no new login.
 */
export function promoteToAdmin(email: string): void {
  const result = spawnSync(
    'uv',
    ['run', '--no-sync', 'python', '-m', 'watify.admin', 'promote', email],
    {
      cwd: new URL('../../backend/', import.meta.url),
      encoding: 'utf8',
    },
  )
  if (result.status !== 0) {
    throw new Error(
      `promote failed (${String(result.status)}): ${result.stderr}${result.error ? String(result.error) : ''}`,
    )
  }
}
