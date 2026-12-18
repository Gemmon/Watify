import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Playlist } from '../api/generated'
import { PlaylistSettingsButton } from './PlaylistSettings'

const api = vi.hoisted(() => ({ updatePlaylist: vi.fn() }))
vi.mock('../api/generated', () => api)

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

function renderSettings() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <PlaylistSettingsButton playlist={playlist} />
    </QueryClientProvider>,
  )
}

describe('playlist settings', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    api.updatePlaylist.mockResolvedValue({})
  })

  it('offers the three levels and sends only what changed', async () => {
    renderSettings()
    await userEvent.click(screen.getByRole('button', { name: 'Edit playlist' }))
    const group = screen.getByRole('group', { name: 'Who can open it' })
    expect(group).toHaveTextContent('Public')
    expect(group).toHaveTextContent('Link only')
    expect(group).toHaveTextContent('Private')
    expect(screen.getByRole('radio', { name: /^Public/ })).toBeChecked()
    await userEvent.click(screen.getByRole('radio', { name: /^Link only/ }))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    expect(api.updatePlaylist).toHaveBeenCalledWith(
      expect.objectContaining({
        path: { playlist_id: 'p1' },
        body: { title: undefined, visibility: 'unlisted' },
      }),
    )
    expect(await screen.findByRole('button', { name: 'Edit playlist' })).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('renames without touching the visibility', async () => {
    renderSettings()
    await userEvent.click(screen.getByRole('button', { name: 'Edit playlist' }))
    const name = screen.getByRole('textbox', { name: 'Name' })
    await userEvent.clear(name)
    await userEvent.type(name, 'Night')
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    expect(api.updatePlaylist).toHaveBeenCalledWith(
      expect.objectContaining({ body: { title: 'Night', visibility: undefined } }),
    )
  })
})
