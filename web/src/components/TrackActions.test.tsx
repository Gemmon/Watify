import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AddToPlaylistButton, LikeButton } from './TrackActions'

const api = vi.hoisted(() => ({
  addPlaylistTrack: vi.fn(),
  createPlaylist: vi.fn(),
  likeTrack: vi.fn(),
  listMyPlaylists: vi.fn(),
}))
vi.mock('../api/generated', () => api)
const liked = vi.hoisted(() => ({ ids: new Set<string>() }))
vi.mock('../lib/queries', () => ({
  useLikedIds: () => ({ data: liked.ids, isPending: false }),
  useProfile: () => ({ data: undefined, isPending: true }),
}))

function renderWithClient(ui: React.ReactNode) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(<QueryClientProvider client={client}>{ui}</QueryClientProvider>)
}

describe('track actions', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    liked.ids = new Set()
  })

  it('shows like as a named icon that says whether it is on', () => {
    liked.ids = new Set(['t1'])
    renderWithClient(<LikeButton trackId="t1" />)
    const button = screen.getByRole('button', { name: 'Liked' })
    expect(button).toHaveAttribute('aria-pressed', 'true')
    expect(button).toHaveAttribute('title', 'Liked')
    expect(button).toHaveTextContent('')
  })

  it('adds the track to a chosen playlist in a dialog and confirms it', async () => {
    api.listMyPlaylists.mockResolvedValue({
      data: { items: [{ id: 'p1', title: 'Evening', removed: false }] },
    })
    api.addPlaylistTrack.mockResolvedValue({})
    renderWithClient(<AddToPlaylistButton trackId="t1" />)
    expect(screen.queryByRole('dialog')).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: 'Add to playlist' }))
    expect(screen.getByRole('dialog', { name: 'Add to a playlist' })).toBeInTheDocument()
    await screen.findByRole('option', { name: 'Evening' })
    await userEvent.click(screen.getByRole('button', { name: 'Add' }))
    expect(await screen.findByText('Added to Evening.')).toBeInTheDocument()
    expect(api.addPlaylistTrack).toHaveBeenCalledWith(
      expect.objectContaining({ path: { playlist_id: 'p1' }, body: { track_id: 't1' } }),
    )
    await userEvent.click(screen.getByRole('button', { name: 'Close' }))
    await waitFor(() => {
      expect(screen.queryByRole('dialog')).toBeNull()
    })
  })
})
