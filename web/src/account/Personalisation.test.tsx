import { fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { setLights, setWave, useLights } from '../lib/lights'
import { setTheme, useTheme } from '../lib/theme'
import { Personalisation } from './Personalisation'

vi.mock('./sections', () => ({
  Section: ({ children }: { children: React.ReactNode }) => <section>{children}</section>,
}))

afterEach(() => {
  setTheme('system')
  setLights('medium')
  setWave(false)
})

it('changes the theme and the lights at once', () => {
  render(<Personalisation />)
  expect(screen.getByRole('radio', { name: 'System' })).toBeChecked()
  expect(screen.getByRole('radio', { name: 'Medium' })).toBeChecked()
  fireEvent.click(screen.getByRole('radio', { name: 'Dark' }))
  const lights = within(screen.getByRole('group', { name: 'Lights' }))
  fireEvent.click(lights.getByRole('radio', { name: 'Off' }))
  expect(useTheme.getState().theme).toBe('dark')
  expect(useLights.getState().lights).toBe('off')
  expect(lights.getByRole('radio', { name: 'Off' })).toBeChecked()

  const wave = within(screen.getByRole('group', { name: 'Waving player' }))
  expect(wave.getByRole('radio', { name: 'Off' })).toBeChecked()
  fireEvent.click(wave.getByRole('radio', { name: 'On' }))
  expect(useLights.getState().wave).toBe(true)
})
