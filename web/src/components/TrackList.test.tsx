import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Track } from '../api/generated'
import { TrackList } from './TrackList'

const player = vi.hoisted(() => ({ playQueue: vi.fn() }))
vi.mock('../player/controller', () => player)
vi.mock('@tanstack/react-router', () => ({
  Link: ({
    children,
    params,
    ...rest
  }: {
    children: React.ReactNode
    params: { trackId: string }
  }) => (
    <a href={`/tracks/${params.trackId}`} {...rest}>
      {children}
    </a>
  ),
}))

function track(id: string, title: string, bpm: number | null = null): Track {
  return {
    id,
    title,
    effective: { genre: bpm ? 'House' : null, style: null, bpm },
    media: { cover_256_url: null, cover_512_url: null },
  } as unknown as Track
}

const TRACKS = [track('a', 'Alpha', 124), track('b', 'Beta'), track('c', 'Gamma')]

describe('TrackList', () => {
  beforeEach(() => {
    player.playQueue.mockReset()
  })

  it('is a named list with genre and BPM next to each title', () => {
    render(<TrackList tracks={TRACKS} label="Results" source="search" />)
    const list = screen.getByRole('list', { name: 'Results' })
    expect(list.querySelectorAll('li')).toHaveLength(3)
    expect(screen.getByText('House · 124 BPM')).toBeInTheDocument()
  })

  it('plays the whole list from the chosen row with the source of the list', async () => {
    render(<TrackList tracks={TRACKS} label="Results" source="recs:for_you" />)
    await userEvent.click(screen.getByRole('button', { name: 'Play Beta' }))
    expect(player.playQueue).toHaveBeenCalledWith(
      [
        expect.objectContaining({ id: 'a' }),
        expect.objectContaining({ id: 'b' }),
        expect.objectContaining({ id: 'c' }),
      ],
      1,
      'recs:for_you',
    )
  })

  it('moves between rows with the arrow keys, Home and End', async () => {
    render(<TrackList tracks={TRACKS} label="Results" source="search" />)
    await userEvent.tab()
    expect(screen.getByRole('link', { name: 'Alpha' })).toHaveFocus()
    await userEvent.keyboard('{ArrowDown}')
    expect(screen.getByRole('link', { name: 'Beta' })).toHaveFocus()
    await userEvent.keyboard('{End}')
    expect(screen.getByRole('link', { name: 'Gamma' })).toHaveFocus()
    await userEvent.keyboard('{ArrowDown}')
    expect(screen.getByRole('link', { name: 'Gamma' })).toHaveFocus()
    await userEvent.keyboard('{ArrowUp}{Home}')
    expect(screen.getByRole('link', { name: 'Alpha' })).toHaveFocus()
  })

  it('leaves the arrow keys alone on the buttons', async () => {
    render(<TrackList tracks={TRACKS} label="Results" source="search" />)
    screen.getByRole('button', { name: 'Play Alpha' }).focus()
    await userEvent.keyboard('{ArrowDown}')
    expect(screen.getByRole('button', { name: 'Play Alpha' })).toHaveFocus()
  })
})
