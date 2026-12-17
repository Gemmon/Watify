import { randomUUID } from 'node:crypto'
import { expect, test, type APIRequestContext, type Locator, type Page } from '@playwright/test'
import { json, signUp } from './helpers.ts'

/**
 * The persistent player (#31): a track keeps playing across three pages, next and
 * previous move through the queue, and the API receives start and end listen events.
 *
 * It needs what CI's web-e2e job starts: the API, the worker (ffmpeg) and SeaweedFS.
 * The test makes its own account and uploads two short generated tracks through the
 * API, the way the upload page will, then likes them so they form a queue.
 */

const SAMPLE_RATE = 8000
const SECONDS = 40

/** A mono 16-bit WAV: a tone at `hz` that swells twice a second, so the waveform has shape. */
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
    const swell = 0.6 + 0.4 * Math.sin(2 * Math.PI * 2 * t)
    wav.writeInt16LE(Math.round(12000 * swell * Math.sin(2 * Math.PI * hz * t)), 44 + i * 2)
  }
  return wav
}

interface Draft {
  track: { id: string }
  upload: { url: string; headers: Record<string, string> }
}

/** Upload, wait for the worker to transcode, publish and like one track. */
async function uploadTrack(
  request: APIRequestContext,
  token: string,
  title: string,
  hz: number,
): Promise<string> {
  const auth = { Authorization: `Bearer ${token}` }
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
  const like = await request.put(`/api/tracks/${id}/like`, { headers: auth })
  expect(like.status()).toBe(204)
  return id
}

/** The parts of the <audio> element the test reads (the e2e tsconfig has no DOM types). */
interface MediaLike {
  paused: boolean
  currentTime: number
  currentSrc: string
  dataset: Record<string, string | undefined>
}

function audioState(audio: Locator) {
  return audio.evaluate((element: MediaLike) => ({
    paused: element.paused,
    time: element.currentTime,
    src: element.currentSrc,
    mark: element.dataset.e2eMark ?? null,
  }))
}

/** Still the same element, not paused, and further along than `after` seconds. */
async function expectPlayingPast(audio: Locator, after: number): Promise<number> {
  await expect
    .poll(
      async () => {
        const state = await audioState(audio)
        return state.mark === 'kept' && !state.paused && state.time > after
      },
      { timeout: 15_000 },
    )
    .toBe(true)
  return (await audioState(audio)).time
}

interface SentEvent {
  track_id: string
  event: 'start' | 'end'
  reason?: string | null
  listened_ms?: number | null
}

function recordListenEvents(page: Page): SentEvent[] {
  const sent: SentEvent[] = []
  page.on('response', (response) => {
    const request = response.request()
    if (request.method() !== 'POST' || !request.url().endsWith('/api/listens')) return
    if (response.status() !== 200) return
    const body = request.postDataJSON() as { events: SentEvent[] }
    sent.push(...body.events)
  })
  return sent
}

test('the player keeps playing across pages, moves through the queue and sends listens', async ({
  page,
}) => {
  test.setTimeout(240_000)
  const logFile = process.env.API_LOG_FILE
  if (!logFile) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')

  const stamp = randomUUID()
  const alpha = `E2E Alpha ${stamp}`
  const beta = `E2E Beta ${stamp}`
  const token = await signUp(page.request, logFile)
  // Likes list newest first: like Beta first so the queue is Alpha, Beta.
  const betaId = await uploadTrack(page.request, token, beta, 330)
  const alphaId = await uploadTrack(page.request, token, alpha, 220)

  const sent = recordListenEvents(page)
  await page.goto('/likes')
  const likes = page.getByRole('list', { name: 'Liked tracks' })
  await expect(likes.getByRole('link', { name: alpha, exact: true })).toBeVisible()
  await expect(likes.getByRole('link', { name: beta, exact: true })).toBeVisible()

  const audio = page.getByTestId('player-audio')
  await audio.evaluate((element: MediaLike) => {
    element.dataset.e2eMark = 'kept'
  })
  await page.getByRole('button', { name: `Play ${alpha}` }).click()
  const player = page.getByRole('region', { name: 'Player' })
  await expect(player.getByTestId('now-playing')).toHaveText(alpha)
  // The heart sits with the other controls (D-084): both tracks were liked above.
  await expect(player.getByRole('button', { name: `Liked: ${alpha}` })).toHaveAttribute(
    'aria-pressed',
    'true',
  )
  let time = await expectPlayingPast(audio, 0.5)

  // Three pages; the same <audio> element plays on through each.
  await likes.getByRole('link', { name: alpha }).click()
  await expect(page.getByRole('heading', { name: alpha })).toBeVisible()
  time = await expectPlayingPast(audio, time)

  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Home' }).click()
  await expect(page.getByRole('heading', { name: 'Home', exact: true })).toBeVisible()
  time = await expectPlayingPast(audio, time)

  await page
    .getByRole('navigation', { name: 'Main' })
    .getByRole('link', { name: 'Liked tracks' })
    .click()
  await expect(page.getByRole('heading', { name: 'Liked tracks' })).toBeVisible()
  await expectPlayingPast(audio, time)

  // Next and previous through the queue.
  const alphaSrc = (await audioState(audio)).src
  await player.getByRole('button', { name: 'Next track' }).click()
  await expect(player.getByTestId('now-playing')).toHaveText(beta)
  await expect.poll(async () => (await audioState(audio)).src).not.toBe(alphaSrc)
  await expectPlayingPast(audio, 0.2)

  await player.getByRole('button', { name: 'Previous track' }).click()
  await expect(player.getByTestId('now-playing')).toHaveText(alpha)
  await expectPlayingPast(audio, 0.2)

  // Listen events reach the API: start and end (skip) for Alpha, the same for Beta,
  // then a new start for Alpha.
  await expect
    .poll(
      () =>
        sent.map(
          (e) =>
            `${e.event}:${e.track_id === alphaId ? 'alpha' : e.track_id === betaId ? 'beta' : '?'}${e.reason ? `:${e.reason}` : ''}`,
        ),
      { timeout: 15_000 },
    )
    .toEqual(['start:alpha', 'end:alpha:skip', 'start:beta', 'end:beta:skip', 'start:alpha'])
  const firstEnd = sent.find((e) => e.event === 'end')
  expect(firstEnd?.listened_ms ?? 0).toBeGreaterThan(1_000)

  // The speed (D-083): set from the player, kept in pitch, and kept for the next track,
  // whose new source would otherwise start again at 1×.
  const rate = () =>
    audio.evaluate((element: { playbackRate: number; preservesPitch: boolean }) => ({
      rate: element.playbackRate,
      pitch: element.preservesPitch,
    }))
  await player.getByRole('button', { name: 'Playback speed: 1.00×' }).click()
  await player.getByRole('slider', { name: 'Speed' }).fill('1.5')
  await expect(player.getByRole('button', { name: 'Playback speed: 1.50×' })).toBeVisible()
  await expect.poll(rate).toEqual({ rate: 1.5, pitch: true })
  await player.getByRole('button', { name: 'Next track' }).click()
  await expect(player.getByTestId('now-playing')).toHaveText(beta)
  await expectPlayingPast(audio, 0.2)
  expect(await rate()).toEqual({ rate: 1.5, pitch: true })
})
