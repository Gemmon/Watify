import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { TYPING_PAUSE_MS } from '../lib/typing'
import { SearchBox } from './SearchBox'

const api = vi.hoisted(() => ({ search: vi.fn() }))
vi.mock('../api/generated', () => api)
const navigate = vi.hoisted(() => vi.fn())
vi.mock('@tanstack/react-router', () => ({ useNavigate: () => navigate }))

function track(id: string, title: string) {
  return { id, title, effective: {}, media: null }
}

function answer(titles: string[], people: string[] = []) {
  return {
    data: {
      tracks: {
        items: titles.map((title, index) => track(`t${String(index + 1)}`, title)),
        next_cursor: null,
      },
      users: people.map((name, index) => ({ id: `u${String(index + 1)}`, display_name: name })),
    },
  }
}

/** A search answer the test sends when it wants to. */
function deferred() {
  let resolve: (value: unknown) => void = () => undefined
  const promise = new Promise((done) => {
    resolve = done
  })
  return { promise, resolve }
}

function setup() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <SearchBox />
      <button type="button">Elsewhere</button>
    </QueryClientProvider>,
  )
  return userEvent.setup({ advanceTimers: vi.advanceTimersByTime.bind(vi) })
}

const box = () => screen.getByRole('combobox', { name: 'Search for tracks and people' })
const list = () => screen.queryByRole('listbox', { name: 'Best matches' })
const pause = () => act(() => vi.advanceTimersByTimeAsync(TYPING_PAUSE_MS))

describe('the quick search in the header', () => {
  beforeEach(() => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    vi.resetAllMocks()
    api.search.mockResolvedValue(
      answer(
        ['Night bus', 'Nightfall', 'Night shift', 'Nights', 'Night owl', 'Sixth'],
        ['Nina', 'Nico', 'Nils', 'Noor'],
      ),
    )
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('lists up to 5 tracks and 3 people after the pause, with one request per pause', async () => {
    const user = setup()
    await user.type(box(), 'night')
    expect(api.search).not.toHaveBeenCalled()
    expect(list()).toBeNull()
    await pause()
    const options = await screen.findAllByRole('option')
    expect(api.search).toHaveBeenCalledTimes(1)
    expect(api.search).toHaveBeenCalledWith(
      expect.objectContaining({ query: { q: 'night', sort: 'relevance', limit: 5 } }),
    )
    expect(box()).toHaveAttribute('aria-expanded', 'true')
    const tracks = within(screen.getByRole('group', { name: 'Tracks' })).getAllByRole('option')
    expect(tracks.map((option) => option.textContent)).toEqual([
      'Night bus',
      'Nightfall',
      'Night shift',
      'Nights',
      'Night owl',
    ])
    const people = within(screen.getByRole('group', { name: 'People' }))
    expect(people.getAllByRole('option')).toHaveLength(3)
    for (const name of ['Nina', 'Nico', 'Nils']) {
      expect(people.getByRole('option', { name })).toBeVisible()
    }
    expect(options.at(-1)).toHaveTextContent('See all results')
  })

  it('opens no list below 2 characters', async () => {
    const user = setup()
    await user.type(box(), 'n')
    await pause()
    expect(api.search).not.toHaveBeenCalled()
    expect(list()).toBeNull()
    expect(box()).toHaveAttribute('aria-expanded', 'false')
  })

  it('says when nothing matches', async () => {
    api.search.mockResolvedValue(answer([]))
    const user = setup()
    await user.type(box(), 'zzz')
    await pause()
    expect(await screen.findByText('No tracks or people match.')).toBeVisible()
    expect(screen.getByRole('option', { name: 'See all results' })).toBeVisible()
  })

  it('opens the highlighted track with the arrow keys and Enter, and empties the box', async () => {
    const user = setup()
    await user.type(box(), 'night')
    await pause()
    await screen.findByRole('option', { name: 'Night bus' })
    await user.keyboard('{ArrowDown}{ArrowDown}')
    expect(screen.getByRole('option', { name: 'Nightfall' })).toHaveAttribute(
      'aria-selected',
      'true',
    )
    expect(box()).toHaveAttribute(
      'aria-activedescendant',
      screen.getByRole('option', { name: 'Nightfall' }).id,
    )
    await user.keyboard('{Enter}')
    expect(navigate).toHaveBeenCalledExactlyOnceWith({
      to: '/tracks/$trackId',
      params: { trackId: 't2' },
    })
    expect(box()).toHaveValue('')
    expect(list()).toBeNull()
  })

  it('opens the highlighted person, reached with the up arrow from the end', async () => {
    const user = setup()
    await user.type(box(), 'night')
    await pause()
    await screen.findByRole('option', { name: 'Night bus' })
    await user.keyboard('{ArrowUp}{ArrowUp}{Enter}')
    expect(navigate).toHaveBeenCalledExactlyOnceWith({
      to: '/users/$userId',
      params: { userId: 'u3' },
    })
  })

  it('opens a track or a person on a click', async () => {
    const user = setup()
    await user.type(box(), 'night')
    await pause()
    await user.click(await screen.findByRole('option', { name: 'Nico' }))
    expect(navigate).toHaveBeenCalledExactlyOnceWith({
      to: '/users/$userId',
      params: { userId: 'u2' },
    })
    expect(box()).toHaveValue('')
  })

  it('opens the search page on Enter with nothing highlighted', async () => {
    const user = setup()
    await user.type(box(), 'night')
    await pause()
    await screen.findByRole('option', { name: 'Night bus' })
    await user.keyboard('{Enter}')
    expect(navigate).toHaveBeenCalledExactlyOnceWith({ to: '/search', search: { q: 'night' } })
    expect(box()).toHaveValue('')
  })

  it('opens the search page from "See all results"', async () => {
    const user = setup()
    await user.type(box(), ' night ')
    await pause()
    await user.click(await screen.findByRole('option', { name: 'See all results' }))
    expect(navigate).toHaveBeenCalledExactlyOnceWith({ to: '/search', search: { q: 'night' } })
  })

  it('closes on Escape and keeps the words', async () => {
    const user = setup()
    await user.type(box(), 'night')
    await pause()
    await screen.findByRole('option', { name: 'Night bus' })
    await user.keyboard('{Escape}')
    expect(list()).toBeNull()
    expect(box()).toHaveValue('night')
    expect(box()).toHaveAttribute('aria-expanded', 'false')
    await user.keyboard('{ArrowDown}')
    expect(list()).toBeVisible()
  })

  it('closes on a click outside and when the focus moves away', async () => {
    const user = setup()
    await user.type(box(), 'night')
    await pause()
    await screen.findByRole('option', { name: 'Night bus' })
    await user.click(document.body)
    expect(list()).toBeNull()
    await user.click(box())
    expect(list()).toBeVisible()
    await user.tab()
    expect(screen.getByRole('button', { name: 'Elsewhere' })).toHaveFocus()
    expect(list()).toBeNull()
    expect(navigate).not.toHaveBeenCalled()
  })

  it('keeps the newer results when an answer to an older query comes late', async () => {
    const older = deferred()
    const newer = deferred()
    api.search.mockReturnValueOnce(older.promise).mockReturnValueOnce(newer.promise)
    const user = setup()
    await user.type(box(), 'ni')
    await pause()
    await user.type(box(), 'ght')
    await pause()
    expect(api.search).toHaveBeenCalledTimes(2)
    expect(api.search).toHaveBeenLastCalledWith(
      expect.objectContaining({ query: expect.objectContaining({ q: 'night' }) as unknown }),
    )
    await act(async () => {
      newer.resolve(answer(['Night bus']))
      await Promise.resolve()
    })
    expect(await screen.findByRole('option', { name: 'Night bus' })).toBeVisible()
    await act(async () => {
      older.resolve(answer(['Nina Simone']))
      await vi.advanceTimersByTimeAsync(50)
    })
    expect(screen.getByRole('option', { name: 'Night bus' })).toBeVisible()
    expect(screen.queryByRole('option', { name: 'Nina Simone' })).toBeNull()
  })

  it('keeps the previous results on screen while the next ones load', async () => {
    const user = setup()
    await user.type(box(), 'night')
    await pause()
    await screen.findByRole('option', { name: 'Night bus' })
    api.search.mockReturnValue(new Promise(() => undefined))
    await user.type(box(), 's')
    await pause()
    expect(api.search).toHaveBeenCalledTimes(2)
    expect(screen.getByRole('option', { name: 'Night bus' })).toBeVisible()
    expect(list()).toHaveAttribute('aria-busy', 'true')
  })
})
