import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState, type ReactNode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Track } from '../api/generated'
import type { SearchParams } from '../lib/search-params'
import { TYPING_PAUSE_MS } from '../lib/typing'
import { SearchPage } from './SearchPage'

const api = vi.hoisted(() => ({ search: vi.fn(), listGenres: vi.fn() }))
vi.mock('../api/generated', () => api)
vi.mock('../player/controller', () => ({ playQueue: vi.fn(), togglePlay: vi.fn() }))
vi.mock('@tanstack/react-router', () => ({
  Link: ({ children }: { children: ReactNode }) => <a href="/">{children}</a>,
}))

function track(id: string, title: string): Track {
  return {
    id,
    title,
    stats: { likes: 0, plays: 0, updated_at: null },
    effective: { genre: null, style: null, bpm: null },
    media: { cover_256_url: null, cover_512_url: null },
  } as unknown as Track
}

function answer(...titles: string[]) {
  return {
    data: {
      tracks: { items: titles.map((title) => track(title, title)), next_cursor: null },
      users: [],
    },
  }
}

/** Plays the router: what the page asks for becomes its next `params`, and the address. */
function setup(initial: SearchParams = {}) {
  const address = vi.fn<(params: SearchParams, options?: { replace?: boolean }) => void>()
  function Page() {
    const [params, setParams] = useState(initial)
    return (
      <SearchPage
        params={params}
        onSearch={(next, options) => {
          address(next, options)
          setParams(next)
        }}
      />
    )
  }
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <Page />
    </QueryClientProvider>,
  )
  return { address, user: userEvent.setup({ advanceTimers: vi.advanceTimersByTime.bind(vi) }) }
}

const field = () => screen.getByRole('searchbox', { name: 'Search words' })
const pause = () => act(() => vi.advanceTimersByTimeAsync(TYPING_PAUSE_MS))

describe('the search page while typing', () => {
  beforeEach(() => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    vi.resetAllMocks()
    api.listGenres.mockResolvedValue({ data: { genres: [{ genre: 'Rock', count: 1 }] } })
    api.search.mockImplementation(({ query }: { query: SearchParams }) =>
      Promise.resolve(query.q === 'night' ? answer('Night bus') : answer('Fresh upload')),
    )
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('updates the results and the address after the pause, without pressing "Search"', async () => {
    const { address, user } = setup({ sort: 'new' })
    expect(await screen.findByText('Fresh upload')).toBeVisible()
    await user.type(field(), 'night')
    expect(address).not.toHaveBeenCalled()
    await pause()
    expect(address).toHaveBeenCalledExactlyOnceWith({ sort: 'new', q: 'night' }, { replace: true })
    expect(await screen.findByText('Night bus')).toBeVisible()
    expect(api.search).toHaveBeenCalledTimes(2)
    expect(field()).toHaveValue('night')
  })

  it('keeps the current results on screen while the next ones load', async () => {
    const { user } = setup()
    expect(await screen.findByText('Fresh upload')).toBeVisible()
    api.search.mockReturnValue(new Promise(() => undefined))
    await user.type(field(), 'night')
    await pause()
    expect(screen.getByText('Fresh upload')).toBeVisible()
    expect(screen.queryByText('Searching…')).toBeNull()
    expect(screen.getByRole('region', { name: 'Results' })).toHaveAttribute('aria-busy', 'true')
  })

  it('shows what an empty query shows once the field is emptied', async () => {
    const { address, user } = setup({ q: 'night' })
    expect(await screen.findByText('Night bus')).toBeVisible()
    await user.clear(field())
    await pause()
    expect(address).toHaveBeenCalledExactlyOnceWith({}, { replace: true })
    expect(await screen.findByText('Fresh upload')).toBeVisible()
  })

  it('still searches at once on Enter, adding an address entry', async () => {
    const { address, user } = setup()
    await user.type(field(), 'night{Enter}')
    expect(address).toHaveBeenCalledExactlyOnceWith({ q: 'night' }, undefined)
    await pause()
    expect(address).toHaveBeenCalledTimes(1)
  })

  it('leaves filters in the panel waiting for "Show results" while typing searches', async () => {
    const { address, user } = setup()
    await user.click(screen.getByRole('button', { name: /^Filters/ }))
    await screen.findByRole('option', { name: 'Rock' })
    await user.selectOptions(screen.getByLabelText('Genre'), 'Rock')
    await user.type(field(), 'night')
    await pause()
    expect(address).toHaveBeenCalledExactlyOnceWith({ q: 'night' }, { replace: true })
    expect(screen.getByLabelText('Genre')).toHaveValue('Rock')
    await user.click(screen.getByRole('button', { name: 'Show results' }))
    expect(address).toHaveBeenLastCalledWith({ q: 'night', genre: 'Rock' }, undefined)
  })
})
