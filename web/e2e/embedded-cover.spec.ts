import { expect, test } from '@playwright/test'

/**
 * The cover inside an audio file, in the upload form (#154, D-093). The API is played by the
 * test: what matters is what the browser shows and what it sends.
 */

const ID = '00000000-0000-7000-8000-000000000154'
const USER = '00000000-0000-7000-8000-000000000001'
const PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
)

/** An MP3's ID3v2.3 tag with `cover` as its front cover, then some bytes of "audio". */
function mp3(cover?: Buffer) {
  const audio = Buffer.alloc(512, 0x55)
  if (!cover) return audio
  const body = Buffer.concat([Buffer.from('\0image/png\0\x03\0', 'latin1'), cover])
  const frame = Buffer.alloc(10)
  frame.write('APIC')
  frame.writeUInt32BE(body.length, 4)
  const size = frame.length + body.length
  const header = Buffer.from([0x49, 0x44, 0x33, 3, 0, 0, 0, 0, size >> 7, size & 127])
  return Buffer.concat([header, frame, body, audio])
}
const audioFile = (name: string, cover?: Buffer) => ({
  name,
  mimeType: 'audio/mpeg',
  buffer: mp3(cover),
})

test('the cover in the file is shown, can be removed or replaced, and is sent', async ({
  page,
}) => {
  const token = `h.${Buffer.from(JSON.stringify({ sub: USER })).toString('base64url')}.s`
  const covers: (Buffer | null)[] = []
  const target = (path: string) => ({
    url: `/api/storage/${path}`,
    method: 'PUT',
    headers: {},
    expires_at: new Date(Date.now() + 3_600_000).toISOString(),
  })
  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    async (route) => {
      const path = new URL(route.request().url()).pathname.slice('/api'.length)
      if (path === '/auth/refresh')
        return route.fulfill({ json: { access_token: token, expires_in: 900 } })
      if (path === '/me/upload-quota')
        return route.fulfill({ json: { limit: 20, remaining: 20, used: 0, resets_at: null } })
      if (path === '/tracks/multipart')
        return route.fulfill({ status: 201, json: { track: { id: ID } } })
      if (path === `/tracks/${ID}/upload-parts`) {
        const parts = { part_size_bytes: 1, size_bytes: 1, missing: [] }
        return route.fulfill({ json: { ...parts, expires_at: target('').expires_at } })
      }
      if (path === `/tracks/${ID}/renew-upload`)
        return route.fulfill({ json: { upload: null, cover_upload: target('cover') } })
      if (path === '/storage/cover') {
        covers.push(route.request().postDataBuffer())
        return route.fulfill({ status: 200 })
      }
      return route.fulfill({ status: 404, json: { title: 'Not found', status: 404 } })
    },
  )
  await page.goto('/upload')
  const files = page.getByRole('list', { name: 'Selected audio files' })
  await page
    .getByLabel('Choose audio file')
    .setInputFiles([
      audioFile('one.mp3', PNG),
      audioFile('two.mp3', PNG),
      audioFile('three.mp3'),
      audioFile('broken.mp3', PNG.subarray(0, 30)),
    ])

  // Each file shows its own cover; one without a cover, or with a damaged one, shows none.
  const one = files.getByRole('img', { name: 'Cover of one.mp3' })
  await expect(one).toBeVisible()
  await expect
    .poll(() => one.evaluate((image: { naturalWidth: number }) => image.naturalWidth))
    .toBe(1)
  await expect(files.getByRole('img')).toHaveCount(2)
  await page.getByRole('button', { name: 'Remove the cover of two.mp3' }).click()
  await expect(files.getByRole('img')).toHaveCount(1)

  // A picked cover is for every file, until it is taken back.
  await page
    .getByLabel('Cover image (optional)')
    .setInputFiles({ name: 'mine.png', mimeType: 'image/png', buffer: PNG })
  await expect(files.getByText('Picked cover')).toHaveCount(4)
  await page.getByRole('button', { name: 'Remove the picked cover' }).click()
  await expect(files.getByRole('img')).toHaveCount(1)

  // What the form shows is what is sent.
  for (const name of ['two.mp3', 'three.mp3', 'broken.mp3'])
    await page.getByRole('button', { name: `Cancel ${name}` }).click()
  await page.getByRole('button', { name: 'Upload', exact: true }).click()
  await expect.poll(() => covers.length).toBe(1)
  expect(covers[0]?.equals(PNG)).toBe(true)
})
