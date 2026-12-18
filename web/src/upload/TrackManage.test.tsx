import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactNode } from 'react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Track } from '../api/generated'
import { TrackEditDialog } from './TrackEditButton'
import { DeleteTrackDialog } from './TrackManage'

const api = vi.hoisted(() => ({
  createTrackCoverUpload: vi.fn(),
  completeTrackCover: vi.fn(),
  deleteTrackCover: vi.fn(),
  discardTrackUpload: vi.fn(),
  listGenres: vi.fn(),
  putTrackOverrides: vi.fn(),
  updateTrack: vi.fn(),
}))
const navigate = vi.hoisted(() => vi.fn())
vi.mock('../api/generated', () => api)
vi.mock('@tanstack/react-router', () => ({ useNavigate: () => navigate }))

const TRACK = {
  id: 't1',
  owner_id: 'u1',
  title: 'Night tram',
  status: 'published',
  cover_processing: false,
  description: null,
  tags: [],
  visibility: 'public',
  media: { cover_256_url: 'https://cdn/cover-256', cover_512_url: 'https://cdn/cover-512' },
  analysis: { top_genre: 'Electronic', bpm: 124 },
  overrides: null,
  effective: { genre: 'Electronic', style: null, bpm: 124 },
} as unknown as Track

const GENRES = { data: { genres: [{ genre: 'Electronic' }, { genre: 'Rock' }] } }

function wrap(children: ReactNode) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(<QueryClientProvider client={client}>{children}</QueryClientProvider>)
}

describe('the cover in the track editor', () => {
  beforeEach(() => {
    Object.values(api).forEach((mock) => mock.mockReset())
    api.listGenres.mockResolvedValue(GENRES)
    URL.createObjectURL = vi.fn(() => 'blob:local')
    URL.revokeObjectURL = vi.fn()
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve({ ok: true })),
    )
  })

  it('sends a picked image only with Save changes', async () => {
    api.createTrackCoverUpload.mockResolvedValue({
      data: { url: 'https://s3/put', method: 'PUT', headers: { 'Content-Type': 'image/png' } },
    })
    api.completeTrackCover.mockResolvedValue({ data: { ...TRACK, cover_processing: true } })
    const onClose = vi.fn()
    wrap(<TrackEditDialog track={TRACK} onClose={onClose} />)
    const file = new File(['png'], 'cover.png', { type: 'image/png' })
    await userEvent.upload(screen.getByLabelText('Change cover'), file)
    expect(screen.getByText('The new cover is used when you save.')).toBeInTheDocument()
    expect(api.createTrackCoverUpload).not.toHaveBeenCalled()

    await userEvent.click(screen.getByRole('button', { name: 'Save changes' }))
    await waitFor(() => {
      expect(onClose).toHaveBeenCalled()
    })
    expect(api.updateTrack).not.toHaveBeenCalled()
    expect(api.createTrackCoverUpload).toHaveBeenCalledWith(
      expect.objectContaining({ body: { content_type: 'image/png' } }),
    )
    expect(fetch).toHaveBeenCalledWith('https://s3/put', expect.objectContaining({ body: file }))
    expect(api.completeTrackCover).toHaveBeenCalledWith(
      expect.objectContaining({ path: { track_id: 't1' } }),
    )
  })

  it('drops a picked image and a removal on Cancel', async () => {
    const onClose = vi.fn()
    wrap(<TrackEditDialog track={TRACK} onClose={onClose} />)
    await userEvent.upload(
      screen.getByLabelText('Change cover'),
      new File(['png'], 'cover.png', { type: 'image/png' }),
    )
    await userEvent.click(screen.getByRole('button', { name: 'Remove cover' }))
    expect(screen.getByText('The cover goes when you save.')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(onClose).toHaveBeenCalled()
    expect(api.createTrackCoverUpload).not.toHaveBeenCalled()
    expect(api.deleteTrackCover).not.toHaveBeenCalled()
  })

  it('removes the cover with Save changes, after the details', async () => {
    api.updateTrack.mockResolvedValue({ data: { ...TRACK, title: 'Day tram' } })
    api.deleteTrackCover.mockResolvedValue({ data: undefined })
    const onClose = vi.fn()
    wrap(<TrackEditDialog track={TRACK} onClose={onClose} />)
    await userEvent.click(screen.getByRole('button', { name: 'Remove cover' }))
    const title = screen.getByLabelText('Title')
    await userEvent.clear(title)
    await userEvent.type(title, 'Day tram')
    await userEvent.click(screen.getByRole('button', { name: 'Save changes' }))
    await waitFor(() => {
      expect(onClose).toHaveBeenCalled()
    })
    expect(api.updateTrack).toHaveBeenCalledWith(
      expect.objectContaining({ body: { title: 'Day tram' } }),
    )
    expect(api.deleteTrackCover).toHaveBeenCalledWith(
      expect.objectContaining({ path: { track_id: 't1' } }),
    )
  })

  it('refuses a file that is not an image before anything is sent', async () => {
    wrap(<TrackEditDialog track={TRACK} onClose={vi.fn()} />)
    const file = new File(['gif'], 'cover.gif', { type: 'image/gif' })
    await userEvent.upload(screen.getByLabelText('Change cover'), file, { applyAccept: false })
    expect(await screen.findByText('Pick a JPEG, PNG or WebP image.')).toBeInTheDocument()
    expect(screen.queryByText('The new cover is used when you save.')).not.toBeInTheDocument()
  })
})

describe('the genre in the track editor', () => {
  beforeEach(() => {
    Object.values(api).forEach((mock) => mock.mockReset())
    api.listGenres.mockResolvedValue(GENRES)
  })

  it('lets the owner change the genre of a published track', async () => {
    api.putTrackOverrides.mockResolvedValue({
      data: { ...TRACK, effective: { ...TRACK.effective, genre: 'Rock' } },
    })
    wrap(<TrackEditDialog track={TRACK} onClose={vi.fn()} />)
    const genre = screen.getByLabelText('Genre')
    await screen.findByRole('option', { name: 'Rock' })
    await userEvent.selectOptions(genre, 'Rock')
    await userEvent.click(screen.getByRole('button', { name: 'Save corrections' }))
    await waitFor(() => {
      expect(api.putTrackOverrides).toHaveBeenCalledWith(
        expect.objectContaining({ path: { track_id: 't1' }, body: { genre: 'Rock' } }),
      )
    })
    expect(api.updateTrack).not.toHaveBeenCalled()
  })

  it('closes after a saved correction, with Cancel at the end or the close button', async () => {
    api.putTrackOverrides.mockResolvedValue({
      data: { ...TRACK, effective: { ...TRACK.effective, genre: 'Rock' } },
    })
    const onClose = vi.fn()
    wrap(<TrackEditDialog track={TRACK} onClose={onClose} />)
    await screen.findByRole('option', { name: 'Rock' })
    await userEvent.selectOptions(screen.getByLabelText('Genre'), 'Rock')
    await userEvent.click(screen.getByRole('button', { name: 'Save corrections' }))
    await waitFor(() => {
      expect(api.putTrackOverrides).toHaveBeenCalled()
    })
    // Save and Cancel come after the corrections, so they are the last buttons.
    const buttons = screen.getAllByRole('button')
    expect(buttons.at(-1)).toHaveTextContent('Cancel')
    expect(buttons.at(-2)).toHaveTextContent('Save changes')
    await userEvent.click(screen.getByRole('button', { name: 'Close dialog' }))
    expect(onClose).toHaveBeenCalledTimes(1)
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(onClose).toHaveBeenCalledTimes(2)
  })

  it('saves the details with Save changes below the corrections', async () => {
    api.updateTrack.mockResolvedValue({ data: { ...TRACK, title: 'Day tram' } })
    const onClose = vi.fn()
    wrap(<TrackEditDialog track={TRACK} onClose={onClose} />)
    const title = screen.getByLabelText('Title')
    await userEvent.clear(title)
    await userEvent.type(title, 'Day tram')
    await userEvent.click(screen.getByRole('button', { name: 'Save changes' }))
    await waitFor(() => {
      expect(onClose).toHaveBeenCalled()
    })
    expect(api.updateTrack).toHaveBeenCalledWith(
      expect.objectContaining({ body: { title: 'Day tram' } }),
    )
    expect(api.putTrackOverrides).not.toHaveBeenCalled()
  })

  it('is not offered before the track is processed', () => {
    wrap(<TrackEditDialog track={{ ...TRACK, status: 'draft' }} onClose={vi.fn()} />)
    expect(screen.queryByRole('button', { name: 'Save corrections' })).not.toBeInTheDocument()
  })
})

describe('DeleteTrackDialog', () => {
  beforeEach(() => {
    Object.values(api).forEach((mock) => mock.mockReset())
    navigate.mockReset()
  })

  it('deletes only after the confirmation, then goes to My uploads', async () => {
    api.discardTrackUpload.mockResolvedValue({ data: undefined })
    const onClose = vi.fn()
    wrap(<DeleteTrackDialog track={TRACK} onClose={onClose} />)
    expect(screen.getByRole('dialog', { name: 'Delete “Night tram”?' })).toBeInTheDocument()
    expect(api.discardTrackUpload).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Delete for good' }))
    await waitFor(() => {
      expect(navigate).toHaveBeenCalledWith({ to: '/uploads' })
    })
    expect(api.discardTrackUpload).toHaveBeenCalledTimes(1)
    expect(onClose).toHaveBeenCalled()
  })

  it('keeps the track when the person changes their mind', async () => {
    const onClose = vi.fn()
    wrap(<DeleteTrackDialog track={TRACK} onClose={onClose} />)
    await userEvent.click(screen.getByRole('button', { name: 'Keep it' }))
    expect(onClose).toHaveBeenCalled()
    expect(api.discardTrackUpload).not.toHaveBeenCalled()
  })
})
