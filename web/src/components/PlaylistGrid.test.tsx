import { render, screen } from '@testing-library/react'
import { expect, it, vi } from 'vitest'
import type { Playlist, PlaylistVisibility } from '../api/generated'
import { PlaylistGrid } from './PlaylistGrid'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ children }: { children: React.ReactNode }) => <a href="/">{children}</a>,
}))

function playlist(title: string, visibility: PlaylistVisibility): Playlist {
  return {
    id: title,
    owner_id: 'u1',
    title,
    visibility,
    removed: false,
    track_count: 0,
    created_at: '',
    updated_at: '',
  }
}

it('names the playlists that are not public', () => {
  render(
    <PlaylistGrid
      label="Playlists"
      playlists={[
        playlist('Open', 'public'),
        playlist('Shared', 'unlisted'),
        playlist('Own', 'private'),
      ]}
    />,
  )
  const [open, shared, own] = screen.getAllByRole('listitem')
  expect(open).not.toHaveTextContent(/Public|Link only|Private/)
  expect(shared).toHaveTextContent('Link only')
  expect(own).toHaveTextContent('Private')
})
