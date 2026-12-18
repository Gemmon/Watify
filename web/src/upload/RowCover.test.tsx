import { fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { TaskView } from './manager'
import { RowCover } from './RowCover'

const removeFoundCover = vi.hoisted(() => vi.fn())
vi.mock('./manager', () => ({ removeFoundCover }))

const found = new File(['found'], 'cover.jpeg', { type: 'image/jpeg' })
const picked = new File(['picked'], 'mine.png', { type: 'image/png' })
const row = {
  id: '1',
  name: 'song.mp3',
  submitted: false,
  cover: { file: found, picked: false },
} as TaskView

describe('RowCover', () => {
  const revoke = vi.fn()
  beforeEach(() => {
    revoke.mockReset()
    URL.createObjectURL = vi.fn((file: Blob) => `blob:${(file as File).name}`)
    URL.revokeObjectURL = revoke
  })

  it('shows the cover found in the file and removes it', () => {
    const { unmount } = render(<RowCover row={row} picked={null} />)
    expect(screen.getByRole('img', { name: 'Cover of song.mp3' })).toHaveAttribute(
      'src',
      'blob:cover.jpeg',
    )
    expect(screen.getByText('Cover found in the file')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Remove the cover of song.mp3' }))
    expect(removeFoundCover).toHaveBeenCalledExactlyOnceWith('1')
    unmount()
    expect(revoke).toHaveBeenCalledExactlyOnceWith('blob:cover.jpeg')
  })

  it('shows the picked cover instead', () => {
    render(<RowCover row={row} picked={picked} />)
    expect(screen.getByRole('img')).toHaveAttribute('src', 'blob:mine.png')
    expect(screen.getByText('Picked cover')).toBeInTheDocument()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })

  it('keeps what was sent after the submit', () => {
    render(<RowCover row={{ ...row, submitted: true }} picked={picked} />)
    expect(screen.getByRole('img')).toHaveAttribute('src', 'blob:cover.jpeg')
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })

  it('is empty without a cover', () => {
    render(<RowCover row={{ ...row, cover: undefined }} picked={null} />)
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
  })
})
