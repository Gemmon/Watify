import { fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, it } from 'vitest'
import { setPlaybackSpeed, usePlaybackSpeed } from './speed'
import { SpeedControl } from './SpeedControl'

afterEach(() => {
  setPlaybackSpeed(1)
})

it('opens a slider that sets the speed and shows the tempo it plays at', () => {
  render(<SpeedControl bpm={128} />)
  const button = screen.getByRole('button', { name: 'Playback speed: 1.00×' })
  expect(button).toHaveAttribute('aria-expanded', 'false')
  fireEvent.click(button)
  expect(screen.getByTestId('speed-bpm')).toHaveTextContent('128 BPM, as recorded')
  expect(screen.getByRole('button', { name: 'Back to 1×' })).toBeDisabled()

  fireEvent.change(screen.getByRole('slider', { name: 'Speed' }), { target: { value: '1.1' } })
  expect(usePlaybackSpeed.getState().speed).toBe(1.1)
  expect(screen.getByRole('button', { name: 'Playback speed: 1.10×' })).toBeVisible()
  expect(screen.getByTestId('speed-bpm')).toHaveTextContent('128 BPM plays at 140.8 BPM')

  fireEvent.click(screen.getByRole('button', { name: 'Back to 1×' }))
  expect(usePlaybackSpeed.getState().speed).toBe(1)
})

it('closes on Escape and says when the track has no tempo', () => {
  render(<SpeedControl bpm={null} />)
  fireEvent.click(screen.getByRole('button', { name: /Playback speed/ }))
  expect(screen.getByText('This track has no tempo yet.')).toBeVisible()
  fireEvent.keyDown(document, { key: 'Escape' })
  expect(screen.queryByRole('group', { name: 'Playback speed' })).toBeNull()
  expect(screen.getByRole('button', { name: /Playback speed/ })).toHaveFocus()
})
