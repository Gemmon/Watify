import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactNode } from 'react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Track } from '../api/generated'
import { CoverEditor, DeleteTrack } from './TrackManage'

const api = vi.hoisted(() => ({
  createTrackCoverUpload: vi.fn(),
  completeTrackCover: vi.fn(),
  deleteTrackCover: vi.fn(),
  discardTrackUpload: vi.fn(),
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
  media: { cover_256_url: 'https://cdn/cover-256', cover_512_url: 'https://cdn/cover-512' },
} as unknown as Track

function wrap(children: ReactNode) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(<QueryClientProvider client={client}>{children}</QueryClientProvider>)
}

describe('CoverEditor', () => {
  beforeEach(() => {
    Object.values(api).forEach((mock) => mock.mockReset())
    URL.createObjectURL = vi.fn(() => 'blob:local')
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve({ ok: true })),
    )
  })

  it('sends a new image to the upload URL and asks the server to use it', async () => {
    api.createTrackCoverUpload.mockResolvedValue({
      data: { url: 'https://s3/put', method: 'PUT', headers: { 'Content-Type': 'image/png' } },
    })
    api.completeTrackCover.mockResolvedValue({ data: { ...TRACK, cover_processing: true } })
    wrap(<CoverEditor track={TRACK} />)
    const file = new File(['png'], 'cover.png', { type: 'image/png' })
    await userEvent.upload(screen.getByLabelText('Change cover'), file)
    await waitFor(() => {
      expect(api.completeTrackCover).toHaveBeenCalledWith(
        expect.objectContaining({ path: { track_id: 't1' } }),
      )
    })
    expect(api.createTrackCoverUpload).toHaveBeenCalledWith(
      expect.objectContaining({ body: { content_type: 'image/png' } }),
    )
    expect(fetch).toHaveBeenCalledWith('https://s3/put', expect.objectContaining({ body: file }))
  })

  it('refuses a file that is not an image before sending anything', async () => {
    wrap(<CoverEditor track={TRACK} />)
    const file = new File(['gif'], 'cover.gif', { type: 'image/gif' })
    await userEvent.upload(screen.getByLabelText('Change cover'), file, { applyAccept: false })
    expect(await screen.findByText('Pick a JPEG, PNG or WebP image.')).toBeInTheDocument()
    expect(api.createTrackCoverUpload).not.toHaveBeenCalled()
  })

  it('removes the cover', async () => {
    api.deleteTrackCover.mockResolvedValue({ data: undefined })
    wrap(<CoverEditor track={TRACK} />)
    await userEvent.click(screen.getByRole('button', { name: 'Remove cover' }))
    await waitFor(() => {
      expect(api.deleteTrackCover).toHaveBeenCalledWith(
        expect.objectContaining({ path: { track_id: 't1' } }),
      )
    })
  })
})

describe('DeleteTrack', () => {
  beforeEach(() => {
    Object.values(api).forEach((mock) => mock.mockReset())
    navigate.mockReset()
  })

  it('asks first, then deletes and goes to My uploads', async () => {
    api.discardTrackUpload.mockResolvedValue({ data: undefined })
    const onDeleted = vi.fn()
    wrap(<DeleteTrack track={TRACK} onDeleted={onDeleted} />)
    await userEvent.click(screen.getByRole('button', { name: 'Delete track' }))
    expect(screen.getByRole('alert')).toHaveTextContent('Delete “Night tram”?')
    expect(api.discardTrackUpload).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Delete for good' }))
    await waitFor(() => {
      expect(navigate).toHaveBeenCalledWith({ to: '/uploads' })
    })
    expect(onDeleted).toHaveBeenCalled()
  })

  it('keeps the track when the person changes their mind', async () => {
    wrap(<DeleteTrack track={TRACK} onDeleted={vi.fn()} />)
    await userEvent.click(screen.getByRole('button', { name: 'Delete track' }))
    await userEvent.click(screen.getByRole('button', { name: 'Keep it' }))
    expect(screen.getByRole('button', { name: 'Delete track' })).toBeInTheDocument()
    expect(api.discardTrackUpload).not.toHaveBeenCalled()
  })
})
