import { act, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import type { Track } from '../api/generated'
import { initialPlayerState, usePlayer } from '../player/store'
import { PlaylistBackdrop } from './PlaylistBackdrop'

const track = (id: string) => ({ id, title: id, media: null }) as unknown as Track
const tracks = [track('a'), track('b')]

describe('the playlist colour', () => {
  afterEach(() => {
    act(() => {
      usePlayer.setState(initialPlayerState)
    })
  })

  it('comes from the first track, then from the one playing when it is in the playlist', () => {
    render(<PlaylistBackdrop playlistId="p1" tracks={tracks} />)
    const backdrop = () => screen.getByTestId('playlist-backdrop')
    expect(backdrop()).toHaveAttribute('data-track-id', 'a')
    act(() => {
      usePlayer.setState({
        tracks: [{ id: 'b', title: 'b', coverUrl: null }],
        order: [0],
        position: 0,
      })
    })
    expect(backdrop()).toHaveAttribute('data-track-id', 'b')
    act(() => {
      usePlayer.setState({
        tracks: [{ id: 'elsewhere', title: 'x', coverUrl: null }],
        order: [0],
        position: 0,
      })
    })
    expect(backdrop()).toHaveAttribute('data-track-id', 'a')
  })

  it('falls back to the playlist art when it is empty', () => {
    render(<PlaylistBackdrop playlistId="p1" tracks={[]} />)
    expect(screen.getByTestId('playlist-backdrop')).toHaveAttribute('data-track-id', '')
  })
})
