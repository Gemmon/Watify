import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { PlaylistCover } from './PlaylistCover'

function cover(id: string, picture = true) {
  return {
    track_id: id,
    cover_256_url: picture ? `/${id}-256` : null,
    cover_512_url: picture ? `/${id}-512` : null,
  }
}

function pictures(container: HTMLElement) {
  return [...container.querySelectorAll('img')].map((image) => image.getAttribute('src'))
}

describe('playlist cover', () => {
  it('puts the first track in front and strips of the next two behind it', () => {
    const { container } = render(
      <PlaylistCover playlistId="p" covers={[cover('a'), cover('b'), cover('c')]} large />,
    )
    // From the back to the front.
    expect(pictures(container)).toEqual(['/c-256', '/b-256', '/a-512'])
    expect(screen.queryByTestId('generated-cover')).toBeNull()
  })

  it('draws the generated art of a track without a picture', () => {
    const { container } = render(
      <PlaylistCover playlistId="p" covers={[cover('a', false), cover('b')]} />,
    )
    expect(pictures(container)).toEqual(['/b-256'])
    expect(screen.getAllByTestId('generated-cover')).toHaveLength(1)
  })

  it('keeps the art of the playlist when it is empty', () => {
    const { container } = render(<PlaylistCover playlistId="p" covers={[]} />)
    expect(pictures(container)).toEqual([])
    expect(screen.getAllByTestId('generated-cover')).toHaveLength(1)
  })
})
