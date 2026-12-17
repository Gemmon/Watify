import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AddToPlaylistButton, LikeButton } from './TrackActions'

const api = vi.hoisted(() => ({
  addPlaylistTrack: vi.fn(),
  createPlaylist: vi.fn(),
  likeTrack: vi.fn(),
  listMyPlaylists: vi.fn(),
  listMyLikes: vi.fn(),
}))
vi.mock('../api/generated', () => api)

function renderWithClient(
  ui: React.ReactNode,
  client = new QueryClient({ defaultOptions: { queries: { retry: false } } }),
) {
  return render(<QueryClientProvider client={client}>{ui}</QueryClientProvider>)
}

describe('track actions', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    api.listMyLikes.mockResolvedValue({ data: { items: [] } })
  })

  it('shows like as a named icon that says whether it is on', async () => {
    api.listMyLikes.mockResolvedValue({ data: { items: [{ track: { id: 't1' } }] } })
    renderWithClient(<LikeButton trackId="t1" likes={1} />)
    const button = await screen.findByRole('button', { name: 'Liked' })
    expect(button).toHaveAttribute('aria-pressed', 'true')
    expect(button).toHaveAttribute('title', 'Liked')
    expect(button).toHaveTextContent('')
  })

  it('in the player names the track and takes the count from a cached copy', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const track = { id: 't1', stats: { likes: 3, plays: 5, updated_at: null } }
    client.setQueryData(['recs', 'home'], { items: [track] })
    api.likeTrack.mockResolvedValue({})
    renderWithClient(<LikeButton trackId="t1" title="Night tram" variant="ghost" />, client)
    const button = await screen.findByRole('button', { name: 'Like: Night tram' })
    await waitFor(() => {
      expect(button).toBeEnabled()
    })
    expect(button).toHaveAttribute('aria-pressed', 'false')
    await userEvent.click(button)
    expect(api.likeTrack).toHaveBeenCalledWith(
      expect.objectContaining({ path: { track_id: 't1' } }),
    )
    expect(client.getQueryData(['recs', 'home'])).toMatchObject({
      items: [{ stats: { likes: 4 } }],
    })
  })

  it('updates all cached copies once and rolls them back when liking fails', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const track = { id: 't1', stats: { likes: 3, plays: 5, updated_at: null } }
    const searchKey = ['search', { q: 'test' }]
    client.setQueryData(['track', 't1'], track)
    client.setQueryData(searchKey, { pages: [{ tracks: { items: [track] } }] })
    let fail: (reason: Error) => void = () => undefined
    api.likeTrack.mockImplementation(
      () =>
        new Promise((_resolve, reject) => {
          fail = reject
        }),
    )
    renderWithClient(<LikeButton trackId="t1" likes={3} />, client)
    const like = await screen.findByRole('button', { name: /^Like$/ })
    await waitFor(() => {
      expect(like).toBeEnabled()
    })
    fireEvent.click(like)
    fireEvent.click(like)
    await waitFor(() => {
      expect(api.likeTrack).toHaveBeenCalledTimes(1)
      expect(client.getQueryData(['track', 't1'])).toEqual({
        ...track,
        stats: { ...track.stats, likes: 4 },
      })
    })
    expect(client.getQueryData(searchKey)).toMatchObject({
      pages: [{ tracks: { items: [{ stats: { likes: 4 } }] } }],
    })
    expect(await screen.findByRole('button', { name: 'Liked' })).toBeDisabled()
    fail(new Error('Failed to like'))
    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Like' })).toHaveAttribute('aria-pressed', 'false')
    expect(client.getQueryData(['track', 't1'])).toEqual(track)
    expect(client.getQueryData(searchKey)).toEqual({ pages: [{ tracks: { items: [track] } }] })
  })

  it('refetches only the track and the likes after a like, and leaves other lists alone', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const track = { id: 't1', stats: { likes: 3, plays: 5, updated_at: null } }
    const other = { id: 't2', stats: { likes: 1, plays: 0, updated_at: null } }
    const similar = { items: [{ track }] }
    const unrelated = { items: [other] }
    client.setQueryData(['track', 't1'], track)
    client.setQueryData(['similar', 't1'], similar)
    client.setQueryData(['recs', 'home'], unrelated)
    client.setQueryData(['me', 'history'], { items: [{ track, played_at: 'x' }] })
    api.likeTrack.mockResolvedValue({})
    renderWithClient(<LikeButton trackId="t1" likes={3} />, client)
    const like = await screen.findByRole('button', { name: /^Like$/ })
    await waitFor(() => {
      expect(like).toBeEnabled()
    })
    fireEvent.click(like)
    await waitFor(() => {
      expect(api.likeTrack).toHaveBeenCalledTimes(1)
      expect(client.getQueryState(['track', 't1'])?.isInvalidated).toBe(true)
    })
    expect(client.getQueryState(['similar', 't1'])?.isInvalidated).toBe(false)
    expect(client.getQueryState(['recs', 'home'])?.isInvalidated).toBe(false)
    expect(client.getQueryData(['similar', 't1'])).toMatchObject({
      items: [{ track: { stats: { likes: 4 } } }],
    })
    expect(client.getQueryData(['me', 'history'])).toMatchObject({
      items: [{ track: { stats: { likes: 4 } } }],
    })
    expect(client.getQueryData(['recs', 'home'])).toBe(unrelated)
  })

  it('keeps the like button usable when loading the liked tracks failed', async () => {
    api.listMyLikes.mockRejectedValue(new Error('offline'))
    renderWithClient(<LikeButton trackId="t1" likes={0} />)
    const like = await screen.findByRole('button', { name: /^Like$/ })
    await waitFor(() => {
      expect(like).toBeEnabled()
    })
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
