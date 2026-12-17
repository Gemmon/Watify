import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Track } from '../api/generated'
import { initialPlayerState, usePlayer } from '../player/store'
import { PlayAllButton } from './PlayAllButton'

const player = vi.hoisted(() => ({ playQueue: vi.fn(), togglePlay: vi.fn() }))
vi.mock('../player/controller', () => player)

const track = (id: string) =>
  ({
    id,
    title: id,
    media: null,
    effective: { genre: null, style: null, bpm: 120 },
    stats: { likes: 0, plays: 0, updated_at: null },
  }) as unknown as Track
const queued = (id: string) => ({ id, title: id, coverUrl: null, coverVersion: null, bpm: 120 })

describe('PlayAllButton', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    usePlayer.setState(initialPlayerState)
  })

  it('loads the rest of a long list before it plays', async () => {
    const loadAll = () => Promise.resolve([track('a'), track('b')])
    render(<PlayAllButton tracks={[track('a')]} source="playlist" loadAll={loadAll} />)
    await userEvent.click(screen.getByRole('button', { name: 'Play all' }))
    expect(player.playQueue).toHaveBeenCalledExactlyOnceWith(
      [queued('a'), queued('b')],
      0,
      'playlist',
    )
  })

  it('pauses the list that is playing', async () => {
    usePlayer.setState({ tracks: [queued('a')], order: [0], source: 'playlist', playing: true })
    render(<PlayAllButton tracks={[track('a')]} source="playlist" />)
    await userEvent.click(screen.getByRole('button', { name: 'Pause' }))
    expect(player.togglePlay).toHaveBeenCalledOnce()
    expect(player.playQueue).not.toHaveBeenCalled()
  })

  it('is off for an empty list', () => {
    render(<PlayAllButton tracks={[]} source="playlist" />)
    expect(screen.getByRole('button', { name: 'Play all' })).toBeDisabled()
  })
})
