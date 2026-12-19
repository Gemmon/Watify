import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Track } from '../api/generated'
import { TrackEditDialog } from './TrackEditButton'

const api = vi.hoisted(() => ({
  listGenres: vi.fn(),
  putTrackOverrides: vi.fn(),
  updateTrack: vi.fn(),
}))
vi.mock('../api/generated', () => api)

const TRACK = {
  id: 't1',
  owner_id: 'u1',
  title: 'Night tram',
  status: 'published',
  cover_processing: false,
  description: null,
  tags: [],
  visibility: 'public',
  media: {},
  analysis: { top_genre: 'Electronic', bpm: 124 },
  overrides: null,
  effective: { genre: 'Electronic', style: null, bpm: 124 },
} as unknown as Track

let current: Track = TRACK

/** The "⋮" menu stands in as a button that opens the panel. */
function Harness() {
  const [open, setOpen] = useState(false)
  return (
    <>
      <button
        onClick={() => {
          setOpen(true)
        }}
      >
        Options
      </button>
      {open && (
        <TrackEditDialog
          track={current}
          onClose={() => {
            setOpen(false)
          }}
        />
      )}
    </>
  )
}

async function openPanel() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <Harness />
    </QueryClientProvider>,
  )
  const opener = screen.getByRole('button', { name: 'Options' })
  opener.focus()
  await userEvent.click(opener)
  return { opener, panel: screen.getByRole('dialog', { name: 'Edit details' }) }
}

const gone = () => screen.queryByRole('dialog', { name: 'Edit details' })

describe('the track edit panel', () => {
  beforeEach(() => {
    Object.values(api).forEach((mock) => mock.mockReset())
    api.listGenres.mockResolvedValue({
      data: { genres: [{ genre: 'Electronic', styles: [{ style: 'Synthwave', track_count: 1 }] }] },
    })
    current = TRACK
  })

  it('opens with the details form and the genre section', async () => {
    await openPanel()
    expect(screen.getByLabelText('Title')).toHaveValue('Night tram')
    expect(screen.getByRole('heading', { name: 'Genre, style and BPM' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Save changes' })).toBeInTheDocument()
  })

  it('closes at once on a backdrop click when nothing changed', async () => {
    const { panel } = await openPanel()
    fireEvent.pointerDown(panel)
    fireEvent.click(panel)
    expect(gone()).not.toBeInTheDocument()
  })

  it('closes at once on the close button and on Escape when nothing changed', async () => {
    const { panel } = await openPanel()
    await userEvent.click(screen.getByRole('button', { name: 'Close' }))
    expect(gone()).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Options' }))
    fireEvent(screen.getByRole('dialog'), new Event('cancel', { cancelable: true }))
    expect(gone()).not.toBeInTheDocument()
    expect(panel).not.toBeInTheDocument()
  })

  it.each([
    [
      'a backdrop click',
      () => {
        fireEvent.pointerDown(screen.getByRole('dialog'))
        fireEvent.click(screen.getByRole('dialog'))
      },
    ],
    [
      'Escape',
      () => fireEvent(screen.getByRole('dialog'), new Event('cancel', { cancelable: true })),
    ],
    ['the close button', () => fireEvent.click(screen.getByRole('button', { name: 'Close' }))],
    ['Cancel', () => fireEvent.click(screen.getByRole('button', { name: 'Cancel' }))],
  ])('asks before %s throws edits away, and Keep editing keeps them', async (_name, close) => {
    await openPanel()
    const title = screen.getByLabelText('Title')
    await userEvent.type(title, ' II')
    close()
    expect(screen.getByText('Discard changes?')).toBeInTheDocument()
    expect(gone()).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Keep editing' }))
    expect(screen.queryByText('Discard changes?')).not.toBeInTheDocument()
    expect(screen.getByLabelText('Title')).toHaveValue('Night tram II')
    close()
    await userEvent.click(screen.getByRole('button', { name: 'Discard' }))
    expect(gone()).not.toBeInTheDocument()
  })

  it('does not close on a click inside the panel', async () => {
    await openPanel()
    await userEvent.click(screen.getByLabelText('Title'))
    await userEvent.click(screen.getByRole('heading', { name: 'Edit details' }))
    expect(gone()).toBeInTheDocument()
  })

  it('puts focus back on the button that opened it', async () => {
    const { opener } = await openPanel()
    await userEvent.click(screen.getByRole('button', { name: 'Close' }))
    expect(opener).toHaveFocus()
  })

  it('does not close when a press began inside and was released on the backdrop', async () => {
    const { panel } = await openPanel()
    fireEvent.pointerDown(screen.getByLabelText('Title'))
    fireEvent.click(panel)
    expect(gone()).toBeInTheDocument()
    expect(screen.queryByText('Discard changes?')).not.toBeInTheDocument()
    // A press on the backdrop itself still closes.
    fireEvent.pointerDown(panel)
    fireEvent.click(panel)
    expect(gone()).not.toBeInTheDocument()
  })

  it('asks before closing with an unsaved correction', async () => {
    await openPanel()
    await userEvent.selectOptions(screen.getByLabelText('Style'), 'No style')
    fireEvent.pointerDown(screen.getByRole('dialog'))
    fireEvent.click(screen.getByRole('dialog'))
    expect(screen.getByText('Discard changes?')).toBeInTheDocument()
  })
})

describe('the style correction', () => {
  beforeEach(() => {
    Object.values(api).forEach((mock) => mock.mockReset())
    api.listGenres.mockResolvedValue({
      data: { genres: [{ genre: 'Electronic', styles: [{ style: 'Synthwave', track_count: 1 }] }] },
    })
    api.putTrackOverrides.mockResolvedValue({ data: TRACK })
    current = {
      ...TRACK,
      analysis: { top_genre: 'Electronic', bpm: 124, top_style: 'K-Pop' },
    } as unknown as Track
  })

  const save = () => userEvent.click(screen.getByRole('button', { name: 'Save corrections' }))

  it('shows what the analysis found and sends no_style for No style', async () => {
    await openPanel()
    expect(
      screen.getByRole('option', { name: 'As found by the analysis (K-Pop)' }),
    ).toBeInTheDocument()
    await userEvent.selectOptions(screen.getByLabelText('Style'), 'No style')
    await save()
    expect(api.putTrackOverrides).toHaveBeenCalledWith(
      expect.objectContaining({ body: { no_style: true } }),
    )
  })

  it('sends style null when going back to the analysis', async () => {
    current = { ...current, overrides: { no_style: true } } as unknown as Track
    await openPanel()
    expect(screen.getByLabelText('Style')).toHaveValue('none')
    await userEvent.selectOptions(
      screen.getByLabelText('Style'),
      'As found by the analysis (K-Pop)',
    )
    await save()
    expect(api.putTrackOverrides).toHaveBeenCalledWith(
      expect.objectContaining({ body: { style: null } }),
    )
  })

  it('sends the text of my own style', async () => {
    await openPanel()
    await userEvent.selectOptions(screen.getByLabelText('Style'), 'My own style')
    await userEvent.type(screen.getByLabelText('My own style'), 'Synthwave')
    await save()
    expect(api.putTrackOverrides).toHaveBeenCalledWith(
      expect.objectContaining({ body: { style: 'Synthwave' } }),
    )
  })
})
