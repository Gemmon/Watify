import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { expect, it, vi } from 'vitest'
import { Dialog } from './dialog'

it('closes with the X, which comes after the content so a form keeps the first focus', async () => {
  const onClose = vi.fn()
  render(
    <Dialog title="Edit" onClose={onClose}>
      <input aria-label="Name" />
    </Dialog>,
  )
  await userEvent.tab()
  expect(screen.getByRole('textbox', { name: 'Name' })).toHaveFocus()
  await userEvent.tab()
  expect(screen.getByRole('button', { name: 'Close window' })).toHaveFocus()
  await userEvent.keyboard('{Enter}')
  expect(onClose).toHaveBeenCalledOnce()
})
