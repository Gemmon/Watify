import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { seek } from './controller'
import { Waveform } from './Waveform'

vi.mock('./controller', () => ({ seek: vi.fn(), currentTimeMs: () => 0 }))

vi.mock('./peaks', async (original) => ({
  ...(await original<typeof import('./peaks')>()),
  loadPeaks: () => Promise.resolve([0.2, 0.8]),
}))

function stubReducedMotion(reduce: boolean) {
  vi.stubGlobal('matchMedia', (query: string): Partial<MediaQueryList> => ({
    matches: reduce && query.includes('reduce'),
    media: query,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
  }))
}

function renderWaveform(disabled = false) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <Waveform trackId="t1" durationMs={60_000} currentMs={15_000} playing disabled={disabled} />
    </QueryClientProvider>,
  )
}

describe('Waveform', () => {
  let frames: ReturnType<typeof vi.fn>

  beforeEach(() => {
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null)
    frames = vi.fn(() => 1)
    vi.stubGlobal('requestAnimationFrame', frames)
    vi.stubGlobal('cancelAnimationFrame', () => undefined)
  })
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('is a labelled seek slider', () => {
    stubReducedMotion(false)
    renderWaveform()
    const slider = screen.getByRole('slider', { name: 'Seek' })
    expect(slider).toHaveAttribute('aria-valuetext', '0:15 of 1:00')
  })

  it('seeks with the keyboard, but not while disabled', () => {
    stubReducedMotion(false)
    const { unmount } = renderWaveform()
    fireEvent.keyDown(screen.getByRole('slider'), { key: 'ArrowRight' })
    expect(seek).toHaveBeenCalledExactlyOnceWith(20_000)
    unmount()
    renderWaveform(true)
    const slider = screen.getByRole('slider')
    expect(slider).toHaveAttribute('aria-disabled', 'true')
    fireEvent.keyDown(slider, { key: 'ArrowRight' })
    fireEvent.click(slider)
    expect(seek).toHaveBeenCalledTimes(1)
  })

  it('animates the playhead while playing', () => {
    stubReducedMotion(false)
    renderWaveform()
    expect(frames).toHaveBeenCalled()
  })

  it('does not animate under prefers-reduced-motion', () => {
    stubReducedMotion(true)
    renderWaveform()
    expect(frames).not.toHaveBeenCalled()
  })
})
