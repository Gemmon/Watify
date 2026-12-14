import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { scrub, seek } from './controller'
import { Waveform } from './Waveform'

vi.mock('./controller', () => ({ seek: vi.fn(), scrub: vi.fn(), currentTimeMs: () => 0 }))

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
      <Waveform
        trackId="t1"
        coverUrl={null}
        durationMs={60_000}
        currentMs={15_000}
        playing
        disabled={disabled}
      />
    </QueryClientProvider>,
  )
}

describe('Waveform', () => {
  let frames: ReturnType<typeof vi.fn>

  beforeEach(() => {
    vi.mocked(seek).mockClear()
    vi.mocked(scrub).mockClear()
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
    fireEvent.pointerDown(slider, { pointerId: 1, button: 0, clientX: 50 })
    fireEvent.pointerUp(slider, { pointerId: 1, clientX: 50 })
    expect(scrub).not.toHaveBeenCalled()
    expect(seek).toHaveBeenCalledTimes(1)
  })

  it('glows in the hue of the cover, only for the track in the player', () => {
    stubReducedMotion(false)
    const { unmount } = renderWaveform()
    expect(screen.getByTestId('waveform-glow')).toHaveClass('opacity-60')
    unmount()
    renderWaveform(true)
    expect(screen.queryByTestId('waveform-glow')).toBeNull()
  })

  describe('drag', () => {
    /** 100 px wide, so one pixel is 600 ms of the minute-long track. */
    function startDrag() {
      stubReducedMotion(false)
      const view = renderWaveform()
      const slider = screen.getByRole('slider')
      slider.setPointerCapture = vi.fn()
      vi.spyOn(slider, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 0, 100, 40))
      fireEvent.pointerDown(slider, { pointerId: 1, button: 0, clientX: 10 })
      fireEvent.pointerMove(slider, { pointerId: 1, clientX: 50 })
      expect(scrub).toHaveBeenLastCalledWith(30_000)
      expect(seek).not.toHaveBeenCalled()
      return { slider, ...view }
    }

    it('shows where it points and seeks once, on release', () => {
      const { slider } = startDrag()
      fireEvent.pointerMove(slider, { pointerId: 2, clientX: 90 }) // another finger
      fireEvent.pointerMove(slider, { pointerId: 1, clientX: 500 }) // past the end
      expect(scrub).toHaveBeenLastCalledWith(60_000)
      fireEvent.pointerUp(slider, { pointerId: 1, clientX: 500 })
      fireEvent.lostPointerCapture(slider, { pointerId: 1 })
      expect(seek).toHaveBeenCalledExactlyOnceWith(60_000)
    })

    it.each([
      ['Escape', (slider: HTMLElement) => fireEvent.keyDown(slider, { key: 'Escape' })],
      ['a cancelled pointer', (slider: HTMLElement) => fireEvent.pointerCancel(slider)],
    ])('leaves playback alone after %s', (_, cancel) => {
      const { slider } = startDrag()
      cancel(slider)
      expect(scrub).toHaveBeenLastCalledWith(null)
      fireEvent.pointerUp(slider, { pointerId: 1, clientX: 50 })
      expect(seek).not.toHaveBeenCalled()
    })

    it('ends when the waveform goes away', () => {
      const { unmount } = startDrag()
      unmount()
      expect(scrub).toHaveBeenLastCalledWith(null)
    })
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
