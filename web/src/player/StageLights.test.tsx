import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { setLights, setWave } from '../lib/lights'
import { StageLights } from './StageLights'
import { initialPlayerState, usePlayer } from './store'

vi.mock('./use-peaks', () => ({ usePeaks: () => ({ data: [0.1, 0.9] }) }))
vi.mock('./controller', () => ({ currentTimeMs: () => 0 }))

function renderLights(reducedMotion: boolean) {
  vi.stubGlobal('matchMedia', () => ({
    matches: reducedMotion,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
  }))
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe = vi.fn()
      disconnect = vi.fn()
    },
  )
  const frames = vi.spyOn(window, 'requestAnimationFrame').mockReturnValue(1)
  render(
    <QueryClientProvider client={new QueryClient()}>
      <StageLights />
    </QueryClientProvider>,
  )
  return frames
}

const inPlayer = {
  tracks: [{ id: 't1', title: 'One', coverUrl: null }],
  order: [0],
  position: 0,
  playing: true,
}

afterEach(() => {
  setLights('medium')
  setWave(false)
  usePlayer.setState(initialPlayerState)
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

describe('StageLights', () => {
  it('is dark while nothing is in the player', () => {
    renderLights(false)
    expect(screen.queryByTestId('stage-lights')).toBeNull()
  })

  it('moves while music plays', () => {
    usePlayer.setState(inPlayer)
    expect(renderLights(false)).toHaveBeenCalled()
    expect(screen.getByTestId('stage-lights')).toBeInTheDocument()
  })

  it('is gone, and does no work, when switched off', () => {
    usePlayer.setState(inPlayer)
    setLights('off')
    expect(renderLights(false)).not.toHaveBeenCalled()
    expect(screen.queryByTestId('stage-lights')).toBeNull()
  })

  it('waves the edge of the player only when asked to, also without the light', () => {
    usePlayer.setState(inPlayer)
    renderLights(false)
    expect(screen.queryByTestId('player-edge')).toBeNull()
    act(() => {
      setWave(true)
      setLights('off')
    })
    expect(screen.getByTestId('player-edge')).toBeInTheDocument()
    expect(screen.getByTestId('stage-lights').children).toHaveLength(1)
  })

  it('stands still under reduced motion', () => {
    usePlayer.setState(inPlayer)
    expect(renderLights(true)).not.toHaveBeenCalled()
    expect(screen.getByTestId('stage-lights')).toBeInTheDocument()
  })
})
