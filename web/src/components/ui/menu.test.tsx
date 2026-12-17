import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { Menu } from './menu'

function renderMenu() {
  const edit = vi.fn()
  const report = vi.fn()
  render(
    <>
      <Menu
        label="Track options"
        items={[
          { label: 'Edit', icon: 'edit', onSelect: edit },
          { label: 'Follow', icon: 'follow', onSelect: vi.fn(), disabled: true },
          { label: 'Report track', icon: 'report', onSelect: report },
        ]}
      />
      <p>Outside</p>
    </>,
  )
  return { edit, report, button: screen.getByRole('button', { name: 'Track options' }) }
}

describe('Menu', () => {
  it('opens on click, focuses the first item and runs the one picked', async () => {
    const { edit, button } = renderMenu()
    expect(button).toHaveAttribute('aria-expanded', 'false')
    await userEvent.click(button)
    expect(button).toHaveAttribute('aria-expanded', 'true')
    expect(screen.getByRole('menuitem', { name: 'Edit' })).toHaveFocus()
    await userEvent.click(screen.getByRole('menuitem', { name: 'Edit' }))
    expect(edit).toHaveBeenCalledOnce()
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()
    expect(button).toHaveFocus()
  })

  it('skips disabled items with the arrow keys and closes on Escape', async () => {
    const { report, button } = renderMenu()
    button.focus()
    await userEvent.keyboard('{ArrowDown}')
    expect(screen.getByRole('menuitem', { name: 'Edit' })).toHaveFocus()
    await userEvent.keyboard('{ArrowDown}')
    expect(screen.getByRole('menuitem', { name: 'Report track' })).toHaveFocus()
    await userEvent.keyboard('{ArrowDown}')
    expect(screen.getByRole('menuitem', { name: 'Edit' })).toHaveFocus()
    await userEvent.keyboard('{End}{Enter}')
    expect(report).toHaveBeenCalledOnce()

    await userEvent.click(button)
    await userEvent.keyboard('{Escape}')
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()
    expect(button).toHaveFocus()
  })

  it('closes on a click outside', async () => {
    const { button } = renderMenu()
    await userEvent.click(button)
    await userEvent.click(screen.getByText('Outside'))
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()
  })
})
