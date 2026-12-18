import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ShareButton } from './ShareButton'

describe('sharing a playlist', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('copies the playlist address', async () => {
    const user = userEvent.setup()
    const write = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue(undefined)
    render(<ShareButton playlistId="p1" />)
    await user.click(screen.getByRole('button', { name: 'Copy link' }))
    expect(write).toHaveBeenCalledWith(`${window.location.origin}/playlists/p1`)
    expect(await screen.findByRole('status')).toHaveTextContent('Link copied.')
  })

  it('shows the address to copy by hand when the clipboard is refused', async () => {
    const user = userEvent.setup()
    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(new Error('denied'))
    render(<ShareButton playlistId="p1" />)
    await user.click(screen.getByRole('button', { name: 'Copy link' }))
    expect(await screen.findByRole('textbox', { name: 'Playlist link' })).toHaveValue(
      `${window.location.origin}/playlists/p1`,
    )
  })
})
