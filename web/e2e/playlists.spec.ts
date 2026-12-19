import { randomUUID } from 'node:crypto'
import { expect, test } from '@playwright/test'
import { bearer, publishTrack } from './fixtures.ts'
import { json, signUpAs } from './helpers.ts'

function logFile(): string {
  const file = process.env.API_LOG_FILE
  if (!file) throw new Error('Set API_LOG_FILE to the API log (JSON lines).')
  return file
}

/**
 * Playlists after D-087: the owner adds a track from the playlist, reorders tracks with the move buttons, makes the playlist
 * "Link only" and copies its link; someone else opens it by that link but does not find it
 * on the owner's profile, and cannot open it at all once it is private. One sign-up only:
 * the CI run verifies every account from one address.
 */
test('reorder a playlist, share it by link, then make it private', async ({
  page,
  context,
  playwright,
  baseURL,
}) => {
  test.setTimeout(300_000)
  const stamp = randomUUID()
  const first = `First ${stamp}`
  const second = `Second ${stamp}`
  const title = `Late trains ${stamp}`

  const owner = await signUpAs(page.request, logFile(), 'playlist-owner', `Owner ${stamp}`)
  const auth = bearer(owner.token)
  const firstId = await publishTrack(page.request, owner.token, first, 330)
  await publishTrack(page.request, owner.token, second, 392)
  const playlist = await json<{ id: string; owner_id: string }>(
    await page.request.post('/api/playlists', { headers: auth, data: { title } }),
  )
  await json(
    await page.request.post(`/api/playlists/${playlist.id}/tracks`, {
      headers: auth,
      data: { track_id: firstId },
    }),
  )

  // Add the second track from the playlist itself (#165).
  await page.goto(`/playlists/${playlist.id}`)
  await expect(page.getByRole('heading', { name: title, exact: true })).toBeVisible()
  const rows = page
    .getByRole('main')
    .getByRole('link', { name: new RegExp(`^(First|Second) ${stamp}$`) })
  await expect(rows).toHaveText([first])
  await page.getByRole('button', { name: 'Add tracks' }).click()
  const adding = page.getByRole('dialog', { name: 'Add tracks' })
  await adding.getByRole('searchbox', { name: 'Search for tracks' }).fill(second)
  await adding.getByRole('button', { name: `Add: ${second}`, exact: true }).click()
  await expect(adding.getByRole('button', { name: `Add again: ${second}` })).toBeVisible()
  await adding.getByRole('button', { name: 'Done' }).click()
  await expect(adding).toBeHidden()

  // Reorder: the second track moves up, and the order stays after a reload.
  await expect(rows).toHaveText([first, second])
  await page.getByRole('button', { name: `Move ${second} up` }).click()
  await expect(rows).toHaveText([second, first])
  await page.reload()
  await expect(rows).toHaveText([second, first])
  await expect(page.getByRole('button', { name: `Move ${second} up` })).toBeDisabled()

  // Make it "Link only" in the settings.
  await page.getByRole('button', { name: 'Edit playlist' }).click()
  const form = page.getByRole('form', { name: 'Edit playlist' })
  await form.getByRole('radio', { name: /Link only/ }).check()
  await form.getByRole('button', { name: 'Save' }).click()
  await expect(form).toBeHidden()

  // Copy the link: the clipboard holds the playlist's own address.
  await context.grantPermissions(['clipboard-read', 'clipboard-write'], {
    origin: baseURL ?? undefined,
  })
  await page.getByRole('button', { name: 'Copy link' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Link copied.' })).toBeVisible()
  // The e2e code has no DOM types: say what the page's clipboard offers.
  type Clipboard = { navigator: { clipboard: { readText: () => Promise<string> } } }
  const copied = await page.evaluate(() =>
    (globalThis as unknown as Clipboard).navigator.clipboard.readText(),
  )
  expect(copied).toBe(`${new URL(baseURL ?? '').origin}/playlists/${playlist.id}`)

  // A guest without an account: the link opens it, the owner's profile does not list it.
  const other = await playwright.request.newContext({ baseURL: baseURL ?? '' })
  try {
    const opened = await other.get(`/api/playlists/${playlist.id}`)
    expect(opened.status(), 'an unlisted playlist opens by its link').toBe(200)
    const listed = await json<{ items: { id: string }[] }>(
      await other.get(`/api/users/${playlist.owner_id}/playlists`),
    )
    expect(listed.items.map((item) => item.id)).not.toContain(playlist.id)

    // Private: only the owner opens it, and the page no longer offers the link.
    await page.getByRole('button', { name: 'Edit playlist' }).click()
    await form.getByRole('radio', { name: /Private/ }).check()
    await form.getByRole('button', { name: 'Save' }).click()
    await expect(form).toBeHidden()
    await expect(page.getByRole('button', { name: 'Copy link' })).toHaveCount(0)
    const closed = await other.get(`/api/playlists/${playlist.id}`)
    expect(closed.status(), 'a private playlist is not found by others').toBe(404)
  } finally {
    await other.dispose()
  }
})
