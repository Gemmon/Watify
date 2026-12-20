import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Playlist } from '../api/generated'
import { AddTracksDialog } from './AddTracks'

const api = vi.hoisted(() => ({ addPlaylistTrack: vi.fn(), search: vi.fn() }))
vi.mock('../api/generated', () => api)

const playlist = {
  id: 'p1',
  owner_id: 'u1',
  title: 'Evening',
  visibility: 'public',
  removed: false,
  track_count: 1,
  created_at: '',
  updated_at: '',
} satisfies Playlist

function track(id: string, title: string) {
  return { id, title, effective: {}, media: null }
}

function answer(...items: ReturnType<typeof track>[]) {
  return { data: { tracks: { items, next_cursor: null }, users: [] } }
}

function openDialog(changes: Partial<Playlist> = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  render(
    <QueryClientProvider client={client}>
      <AddTracksDialog
        playlist={{ ...playlist, ...changes }}
        presentIds={new Set(['t1'])}
        onClose={vi.fn()}
      />
    </QueryClientProvider>,
  )
  return invalidate
}

describe('adding tracks from the playlist', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    api.addPlaylistTrack.mockResolvedValue({})
    api.search.mockResolvedValue(answer(track('t1', 'Dawn'), track('t2', 'Dusk')))
  })

  it('offers the newest tracks, adds one and stays open for the next', async () => {
    const invalidate = openDialog()
    expect(await screen.findByRole('button', { name: 'Add again: Dawn' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Add: Dusk' }))
    expect(api.addPlaylistTrack).toHaveBeenCalledWith(
      expect.objectContaining({ path: { playlist_id: 'p1' }, body: { track_id: 't2' } }),
    )
    expect(await screen.findByRole('button', { name: 'Add again: Dusk' })).toBeEnabled()
    expect(screen.getByRole('dialog', { name: 'Add tracks' })).toBeInTheDocument()
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['playlist', 'p1'] })
  })

  it('searches once typing pauses, not for every letter', async () => {
    openDialog()
    await screen.findByText('Dawn')
    api.search.mockResolvedValue(answer(track('t3', 'Night bus')))
    await userEvent.type(screen.getByRole('searchbox', { name: 'Search for tracks' }), 'night')
    expect(await screen.findByText('Night bus')).toBeInTheDocument()
    expect(screen.queryByText('Dawn')).toBeNull()
    expect(api.search).toHaveBeenCalledTimes(2)
    expect(api.search).toHaveBeenLastCalledWith(
      expect.objectContaining({ query: { q: 'night', limit: 20 } }),
    )
  })

  it('finds tracks in the chosen tempo, with and without a phrase', async () => {
    openDialog()
    await screen.findByText('Dawn')
    api.search.mockResolvedValue(answer(track('t3', 'Night bus')))
    const slider = screen.getByRole('slider', { name: 'Tempo' })
    fireEvent.change(slider, { target: { value: '90' } })
    fireEvent.change(slider, { target: { value: '128' } })
    expect(await screen.findByText('Night bus')).toBeInTheDocument()
    expect(screen.getByText('The newest tracks · 118 to 138 BPM')).toBeInTheDocument()
    // One request for the whole move.
    expect(api.search).toHaveBeenCalledTimes(2)
    expect(api.search).toHaveBeenLastCalledWith(
      expect.objectContaining({ query: { bpm_min: 118, bpm_max: 138, limit: 20 } }),
    )

    await userEvent.click(screen.getByRole('button', { name: 'Add: Night bus' }))
    expect(await screen.findByRole('button', { name: 'Add again: Night bus' })).toBeEnabled()
    expect(slider).toHaveValue('128')

    await userEvent.type(screen.getByRole('searchbox', { name: 'Search for tracks' }), 'bus')
    await waitFor(() => {
      expect(api.search).toHaveBeenLastCalledWith(
        expect.objectContaining({ query: { q: 'bus', bpm_min: 118, bpm_max: 138, limit: 20 } }),
      )
    })

    await userEvent.click(screen.getByRole('checkbox', { name: 'Any BPM' }))
    await waitFor(() => {
      expect(api.search).toHaveBeenLastCalledWith(
        expect.objectContaining({ query: { q: 'bus', limit: 20 } }),
      )
    })
  })

  it('says when nothing is in the chosen tempo', async () => {
    api.search.mockResolvedValue(answer())
    openDialog()
    fireEvent.change(screen.getByRole('slider', { name: 'Tempo' }), { target: { value: '60' } })
    expect(await screen.findByText('Nothing found at 50 to 70 BPM.')).toBeInTheDocument()
  })

  it('says when nothing matches', async () => {
    api.search.mockResolvedValue(answer())
    openDialog()
    expect(await screen.findByText('Nothing found.')).toBeInTheDocument()
  })

  it('shows the error and leaves the track to be added again', async () => {
    api.addPlaylistTrack.mockRejectedValue(new Error('no'))
    openDialog()
    await userEvent.click(await screen.findByRole('button', { name: 'Add: Dusk' }))
    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Add: Dusk' })).toBeEnabled()
  })

  it('adds nothing to a full playlist', async () => {
    openDialog({ track_count: 500 })
    expect(await screen.findByRole('button', { name: 'Add: Dusk' })).toBeDisabled()
    expect(screen.getByText('The playlist is full: it holds 500 tracks.')).toBeInTheDocument()
  })
})
