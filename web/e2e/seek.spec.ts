import { expect, test } from '@playwright/test'

/**
 * Dragging on the waveform (#127) in a real browser: the shown time follows the pointer and
 * the audio jumps once, on release. The API is mocked and the stream is a short silent WAV.
 */

const SECONDS = 40
const RATE = 8000
const ID = '00000000-0000-7000-8000-000000000001'

function silentWav(): Buffer {
  const wav = Buffer.alloc(44 + RATE * SECONDS, 128) // 8-bit PCM: 128 is silence
  wav.write('RIFF', 0)
  wav.writeUInt32LE(36 + RATE * SECONDS, 4)
  wav.write('WAVEfmt ', 8)
  wav.writeUInt32LE(16, 16)
  wav.writeUInt16LE(1, 20) // PCM
  wav.writeUInt16LE(1, 22) // mono
  wav.writeUInt32LE(RATE, 24)
  wav.writeUInt32LE(RATE, 28)
  wav.writeUInt16LE(1, 32)
  wav.writeUInt16LE(8, 34)
  wav.write('data', 36)
  wav.writeUInt32LE(RATE * SECONDS, 40)
  return wav
}

/** The parts of the <audio> element the test reads (the e2e tsconfig has no DOM types). */
interface MediaLike {
  currentTime: number
  duration: number
  addEventListener: (name: string, listener: () => void) => void
  dataset: Record<string, string | undefined>
}

test('drag the waveform to seek, and Escape to leave playback alone', async ({ page }) => {
  const track = {
    id: ID,
    owner_id: '00000000-0000-7000-8000-999999999999',
    title: 'Silence',
    tags: [],
    visibility: 'public',
    status: 'published',
    duration_ms: SECONDS * 1000,
    analysis: null,
    overrides: null,
    stats: { likes: 0, plays: 0, updated_at: null },
    effective: { genre: null, style: null, bpm: null },
    media: null,
  }
  const wav = silentWav()
  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    (route) => {
      const path = new URL(route.request().url()).pathname
      if (path === '/api/tracks')
        return route.fulfill({ json: { items: [track], next_cursor: null } })
      if (path === `/api/tracks/${ID}`) return route.fulfill({ json: track })
      if (path === `/api/tracks/${ID}/stream`) {
        const expires = new Date(Date.now() + 3_600_000).toISOString()
        return route.fulfill({ json: { url: '/api/silence.wav', expires_at: expires } })
      }
      if (path === '/api/silence.wav') {
        // Seeking needs byte ranges.
        const from = Number(/bytes=(\d+)-/.exec(route.request().headers().range ?? '')?.[1] ?? 0)
        return route.fulfill({
          status: 206,
          contentType: 'audio/wav',
          headers: {
            'accept-ranges': 'bytes',
            'content-range': `bytes ${String(from)}-${String(wav.length - 1)}/${String(wav.length)}`,
          },
          body: wav.subarray(from),
        })
      }
      return route.fulfill({ status: 401, json: { title: 'Unauthorized', status: 401 } })
    },
  )
  await page.goto('/')
  await page.getByRole('button', { name: 'Play Silence' }).focus()
  await page.keyboard.press('Enter')
  const audio = page.getByTestId('player-audio')
  await expect.poll(() => audio.evaluate((element: MediaLike) => element.duration)).toBe(SECONDS)
  const player = page.getByRole('region', { name: 'Player' })
  await player.getByRole('button', { name: 'Pause' }).click()
  await audio.evaluate((element: MediaLike) => {
    element.dataset.seeks = '0'
    element.addEventListener('seeking', () => {
      element.dataset.seeks = String(Number(element.dataset.seeks) + 1)
    })
  })
  const before = await audio.evaluate((element: MediaLike) => element.currentTime)

  const slider = player.getByRole('slider', { name: 'Seek' })
  const box = await slider.boundingBox()
  if (!box) throw new Error('No waveform.')
  const at = (part: number) => box.x + box.width * part
  const y = box.y + box.height / 2

  // Escape: the time goes back and nothing was sought.
  await page.mouse.move(at(0.1), y)
  await page.mouse.down()
  await page.mouse.move(at(0.75), y - 200, { steps: 5 }) // off the waveform: still dragging
  await expect(slider).toHaveAttribute('aria-valuetext', '0:30 of 0:40')
  await expect(player.getByText('0:30 / 0:40')).toBeVisible()
  expect(await audio.evaluate((element: MediaLike) => element.currentTime)).toBe(before)
  await page.keyboard.press('Escape')
  await page.mouse.up()
  await expect(slider).not.toHaveAttribute('aria-valuetext', '0:30 of 0:40')
  await expect(audio).toHaveAttribute('data-seeks', '0')

  // Release: one jump to where the pointer was.
  await page.mouse.move(at(0.1), y)
  await page.mouse.down()
  await page.mouse.move(at(0.5), y, { steps: 8 })
  await page.mouse.up()
  await expect(audio).toHaveAttribute('data-seeks', '1')
  await expect(slider).toHaveAttribute('aria-valuetext', '0:20 of 0:40')

  // A click still works.
  await page.mouse.click(at(0.25), y)
  await expect(slider).toHaveAttribute('aria-valuetext', '0:10 of 0:40')
})
