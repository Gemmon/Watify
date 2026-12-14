import { fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { setLights, useLights } from '../lib/lights'
import { setTheme, useTheme } from '../lib/theme'
import { Personalisation } from './Personalisation'

vi.mock('./sections', () => ({
  Section: ({ children }: { children: React.ReactNode }) => <section>{children}</section>,
}))

afterEach(() => {
  setTheme('system')
  setLights('medium')
})

it('changes the theme and the lights at once', () => {
  render(<Personalisation />)
  expect(screen.getByRole('radio', { name: 'System' })).toBeChecked()
  expect(screen.getByRole('radio', { name: 'Medium' })).toBeChecked()
  fireEvent.click(screen.getByRole('radio', { name: 'Dark' }))
  fireEvent.click(screen.getByRole('radio', { name: 'Off' }))
  expect(useTheme.getState().theme).toBe('dark')
  expect(useLights.getState().lights).toBe('off')
  expect(screen.getByRole('radio', { name: 'Off' })).toBeChecked()
})
