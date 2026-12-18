import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Playlist } from '../api/generated'
import { DeletePlaylistButton } from './DeletePlaylist'

const api = vi.hoisted(() => ({ deletePlaylist: vi.fn() }))
const navigate = vi.hoisted(() => vi.fn())
vi.mock('../api/generated', () => api)
vi.mock('@tanstack/react-router', () => ({ useNavigate: () => navigate }))

const playlist = {
  id: 'p1',
  owner_id: 'u1',
  title: 'Evening',
  visibility: 'public',
  removed: false,
  track_count: 0,
  created_at: '',
  updated_at: '',
} satisfies Playlist

function renderButton() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  client.setQueryData(['playlist', 'p1', 'info'], playlist)
  render(
    <QueryClientProvider client={client}>
      <DeletePlaylistButton playlist={playlist} />
    </QueryClientProvider>,
  )
  return client
}

describe('deleting a playlist', () => {
  beforeEach(() => {
    vi.resetAllMocks()
  })

  it('asks first, then deletes and goes to the library', async () => {
    api.deletePlaylist.mockResolvedValue({})
    const client = renderButton()
    await userEvent.click(screen.getByRole('button', { name: 'Delete playlist' }))
    expect(screen.getByRole('dialog', { name: 'Delete “Evening”?' })).toBeInTheDocument()
    expect(api.deletePlaylist).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Delete for good' }))
    expect(api.deletePlaylist).toHaveBeenCalledWith(
      expect.objectContaining({ path: { playlist_id: 'p1' } }),
    )
    await vi.waitFor(() => {
      expect(navigate).toHaveBeenCalledWith({ to: '/library' })
      expect(client.getQueryData(['playlist', 'p1', 'info'])).toBeUndefined()
    })
  })

  it('keeps the playlist when the owner changes their mind', async () => {
    renderButton()
    await userEvent.click(screen.getByRole('button', { name: 'Delete playlist' }))
    await userEvent.click(screen.getByRole('button', { name: 'Keep it' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(api.deletePlaylist).not.toHaveBeenCalled()
  })

  it('stays on the page with the error when the server refuses', async () => {
    api.deletePlaylist.mockRejectedValue(new Error('no'))
    renderButton()
    await userEvent.click(screen.getByRole('button', { name: 'Delete playlist' }))
    await userEvent.click(screen.getByRole('button', { name: 'Delete for good' }))
    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(navigate).not.toHaveBeenCalled()
  })
})
