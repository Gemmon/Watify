import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { coverArt } from '../lib/cover-art'
import { Cover } from './Cover'

describe('Cover', () => {
  it('shows the uploaded image when there is one', () => {
    const { container } = render(<Cover trackId="a" url="https://media.test/a.webp" />)
    expect(container.querySelector('img')).toHaveAttribute('src', 'https://media.test/a.webp')
    expect(screen.queryByTestId('generated-cover')).not.toBeInTheDocument()
  })

  it('draws a cover when there is no image', () => {
    render(<Cover trackId="a" url={null} />)
    expect(screen.getByTestId('generated-cover')).toBeInTheDocument()
  })

  it('gives a track the same art every time, and other tracks other art', () => {
    expect(coverArt('a')).toEqual(coverArt('a'))
    expect(coverArt('a')).not.toEqual(coverArt('b'))
  })
})
