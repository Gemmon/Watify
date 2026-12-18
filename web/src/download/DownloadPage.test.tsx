import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { AndroidRelease } from '../api/generated'
import { CHOICE_KEY } from '../lib/android-download'
import { APK_LINK, DownloadPage } from './DownloadPage'

const getAndroidRelease = vi.fn()
vi.mock('../api/generated', () => ({
  getAndroidRelease: (options: unknown) => getAndroidRelease(options) as unknown,
}))

const release: AndroidRelease = {
  version_code: 10200,
  version_name: '1.2.0',
  min_sdk: 26,
  size_bytes: 24_600_000,
  sha256: 'ab'.repeat(32),
  signing_cert_sha256: '6C:60:F5:C2',
  released_at: '2026-12-20T10:00:00Z',
  notes: 'Fixes the queue.\nAdds a speed control.',
  download_url: 'https://r2.example/signed',
  download_expires_at: '2026-12-20T11:00:00Z',
}

function problem(status: number, type: string) {
  return { type, title: 'x', status }
}

function renderPage(next?: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <DownloadPage next={next} />
    </QueryClientProvider>,
  )
}

/** jsdom cannot navigate: a click on a link must not try. */
function stopNavigation() {
  document.addEventListener('click', (event) => {
    event.preventDefault()
  })
}

describe('the download page', () => {
  beforeEach(() => {
    localStorage.clear()
    getAndroidRelease.mockReset()
  })

  it('shows the release, the install steps and the values to check', async () => {
    getAndroidRelease.mockResolvedValue({ data: release })
    renderPage()
    expect(
      await screen.findByRole('heading', { name: 'Watify for Android', level: 1 }),
    ).toBeVisible()
    expect(await screen.findByText('1.2.0')).toBeVisible()
    expect(screen.getByText('24.6 MB')).toBeVisible()
    expect(screen.getByText('Android 8.0 or newer')).toBeVisible()
    expect(screen.getByText(/Fixes the queue/)).toBeVisible()
    expect(screen.getByRole('heading', { name: 'How to install' })).toBeVisible()
    expect(screen.getAllByRole('listitem')).toHaveLength(3)
    expect(screen.getByRole('heading', { name: 'Google Play Protect' })).toBeVisible()
    expect(screen.getByText(release.sha256)).toBeVisible()
    expect(screen.getByText(release.signing_cert_sha256)).toBeVisible()
    expect(screen.getByText(/apksigner verify --print-certs/)).toBeVisible()
  })

  it('links the download to the stable address, not to the expiring URL', async () => {
    getAndroidRelease.mockResolvedValue({ data: release })
    renderPage()
    const link = await screen.findByRole('link', { name: 'Download the app' })
    expect(link).toHaveAttribute('href', APK_LINK)
    expect(APK_LINK).toBe('/api/app/android/apk')
    expect(document.body.innerHTML).not.toContain('r2.example')
  })

  it('remembers "app" when the download starts', async () => {
    stopNavigation()
    getAndroidRelease.mockResolvedValue({ data: release })
    renderPage()
    await userEvent.click(await screen.findByRole('link', { name: 'Download the app' }))
    expect(localStorage.getItem(CHOICE_KEY)).toBe('app')
  })

  it('goes back to where the visitor came from and remembers "browser"', async () => {
    stopNavigation()
    getAndroidRelease.mockResolvedValue({ data: release })
    renderPage('/playlists/abc?x=1')
    const link = await screen.findByRole('link', { name: 'Continue in the browser' })
    expect(link).toHaveAttribute('href', '/playlists/abc?x=1')
    await userEvent.click(link)
    expect(localStorage.getItem(CHOICE_KEY)).toBe('browser')
  })

  it('continues to the home page when there is no next', async () => {
    getAndroidRelease.mockResolvedValue({ data: release })
    renderPage()
    expect(await screen.findByRole('link', { name: 'Continue in the browser' })).toHaveAttribute(
      'href',
      '/',
    )
  })

  it('leaves the release notes out when there are none', async () => {
    getAndroidRelease.mockResolvedValue({ data: { ...release, notes: '  ' } })
    renderPage()
    await screen.findByRole('link', { name: 'Download the app' })
    expect(screen.queryByRole('heading', { name: 'What is new' })).toBeNull()
  })

  it('names an API level it has no Android version for', async () => {
    getAndroidRelease.mockResolvedValue({ data: { ...release, min_sdk: 99 } })
    renderPage()
    expect(await screen.findByText('Android API level 99 or newer')).toBeVisible()
  })

  it('says the app is for phones on a desktop, and keeps the download', async () => {
    getAndroidRelease.mockResolvedValue({ data: release })
    renderPage()
    // jsdom's agent is neither an Android phone nor a bot.
    expect(await screen.findByText(/The app is for Android phones/)).toBeVisible()
    expect(screen.getByRole('link', { name: 'Download the app' })).toBeVisible()
  })

  it('says the app is not available yet when there is no release, and offers only the browser', async () => {
    getAndroidRelease.mockRejectedValue(
      problem(404, 'https://watify.app/problems/no-android-release'),
    )
    renderPage('/x')
    expect(await screen.findByText('The Android app is not available yet.')).toBeVisible()
    expect(screen.queryByRole('link', { name: 'Download the app' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Retry' })).toBeNull()
    expect(screen.getByRole('link', { name: 'Continue in the browser' })).toHaveAttribute(
      'href',
      '/x',
    )
  })

  it.each([503, 429])('shows a quiet error with a retry for %i', async (status) => {
    getAndroidRelease.mockRejectedValueOnce(problem(status, 'about:blank'))
    getAndroidRelease.mockResolvedValueOnce({ data: release })
    renderPage()
    expect(await screen.findByText(/could not be loaded/)).toBeVisible()
    expect(screen.queryByRole('link', { name: 'Download the app' })).toBeNull()
    expect(screen.getByRole('link', { name: 'Continue in the browser' })).toBeVisible()
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    await waitFor(() => {
      expect(screen.getByRole('link', { name: 'Download the app' })).toBeVisible()
    })
  })

  it('copies a value', async () => {
    getAndroidRelease.mockResolvedValue({ data: release })
    renderPage()
    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
    await userEvent.click(
      await screen.findByRole('button', { name: 'Copy Signing certificate SHA-256' }),
    )
    expect(writeText).toHaveBeenCalledWith(release.signing_cert_sha256)
    await waitFor(() => {
      expect(screen.getByText('Copied')).toBeInTheDocument()
    })
  })
})
