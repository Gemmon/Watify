import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'
import type { SearchParams } from '../lib/search-params'
import { SearchForm } from './SearchForm'

/** Plays the router: what the form asks for becomes its next `params`. */
function setup(initial: SearchParams = {}) {
  const onSearch = vi.fn<(params: SearchParams) => void>()
  function Page() {
    const [params, setParams] = useState(initial)
    return (
      <SearchForm
        params={params}
        genres={['Electronic', 'Rock']}
        onSearch={(next) => {
          onSearch(next)
          setParams(next)
        }}
      />
    )
  }
  render(<Page />)
  return { onSearch, user: userEvent.setup() }
}

const toggle = () => screen.getByRole('button', { name: /^Filters/ })
const slider = () => screen.getByRole('slider', { name: 'Tempo' })
const anyBpm = () => screen.getByRole('checkbox', { name: 'Any BPM' })
const panel = () => screen.queryByRole('group', { name: 'Filters' })

describe('SearchForm', () => {
  it('keeps the filters folded until asked for', async () => {
    const { user } = setup()
    expect(panel()).toBeNull()
    expect(toggle()).toHaveAttribute('aria-expanded', 'false')
    await user.click(toggle())
    expect(panel()).toBeVisible()
    expect(toggle()).toHaveAttribute('aria-expanded', 'true')
  })

  it('applies the panel on "Show results", folds it and keeps the focus in the form', async () => {
    const { onSearch, user } = setup({ q: 'night', sort: 'new' })
    await user.click(toggle())
    await user.selectOptions(screen.getByLabelText('Genre'), 'Rock')
    fireEvent.change(slider(), { target: { value: '128' } })
    expect(onSearch).not.toHaveBeenCalled()
    await user.click(screen.getByRole('button', { name: 'Show results' }))
    expect(onSearch).toHaveBeenCalledExactlyOnceWith({
      q: 'night',
      genre: 'Rock',
      bpm_min: 118,
      bpm_max: 138,
      sort: 'new',
    })
    expect(panel()).toBeNull()
    expect(toggle()).toHaveTextContent('Filters (2)')
    expect(toggle()).toHaveFocus()
  })

  it('forgets changes when the panel is folded without applying them', async () => {
    const { onSearch, user } = setup()
    await user.click(toggle())
    await user.selectOptions(screen.getByLabelText('Genre'), 'Rock')
    await user.click(toggle())
    await user.type(screen.getByLabelText('Search words'), 'tram{Enter}')
    expect(onSearch).toHaveBeenCalledExactlyOnceWith({ q: 'tram' })
  })

  it('removes one filter at once and keeps the rest, typed words included', async () => {
    const { onSearch, user } = setup({ genre: 'Rock', bpm_min: 118, bpm_max: 138, key: 'A minor' })
    expect(toggle()).toHaveTextContent('Filters (3)')
    await user.type(screen.getByLabelText('Search words'), 'tram')
    await user.click(screen.getByRole('button', { name: 'Remove filter: 118 to 138 BPM' }))
    expect(onSearch).toHaveBeenLastCalledWith({ genre: 'Rock', key: 'A minor' })
    expect(screen.getByLabelText('Search words')).toHaveValue('tram')
    expect(toggle()).toHaveFocus()
    await user.click(toggle())
    expect(anyBpm()).toBeChecked()
    expect(screen.getByLabelText('Genre')).toHaveValue('Rock')
  })

  it('clears every filter but not the words or the order', async () => {
    const { onSearch, user } = setup({ q: 'night', genre: 'Rock', key: 'A', sort: 'popular' })
    await user.click(screen.getByRole('button', { name: 'Clear all' }))
    expect(onSearch).toHaveBeenLastCalledWith({ q: 'night', sort: 'popular' })
    expect(screen.queryByRole('list', { name: 'Active filters' })).toBeNull()
  })

  it('has no tempo filter until the slider moves, and drops it again with "Any BPM"', async () => {
    const { onSearch, user } = setup()
    await user.click(toggle())
    expect(anyBpm()).toBeChecked()
    fireEvent.change(slider(), { target: { value: '90' } })
    expect(anyBpm()).not.toBeChecked()
    expect(slider()).toHaveAttribute('aria-valuetext', '90 BPM ±10')
    await user.click(anyBpm())
    expect(slider()).toHaveValue('90')
    await user.click(screen.getByRole('button', { name: 'Show results' }))
    expect(onSearch).toHaveBeenLastCalledWith({})
    await user.click(toggle())
    await user.click(anyBpm())
    await user.click(screen.getByRole('button', { name: 'Show results' }))
    expect(onSearch).toHaveBeenLastCalledWith({ bpm_min: 80, bpm_max: 100 })
  })

  it('turns the ticking off and on without touching the filters', async () => {
    const { onSearch, user } = setup()
    await user.click(toggle())
    await user.click(screen.getByRole('button', { name: 'Turn tempo ticking off' }))
    await user.click(screen.getByRole('button', { name: 'Turn tempo ticking on' }))
    expect(screen.getByRole('button', { name: 'Turn tempo ticking off' })).toBeVisible()
    expect(anyBpm()).toBeChecked()
    expect(onSearch).not.toHaveBeenCalled()
  })

  it('sorts at once', async () => {
    const { onSearch, user } = setup({ q: 'night' })
    await user.selectOptions(screen.getByLabelText('Sort by'), 'new')
    expect(onSearch).toHaveBeenLastCalledWith({ q: 'night', sort: 'new' })
    await user.selectOptions(screen.getByLabelText('Sort by'), 'relevance')
    expect(onSearch).toHaveBeenLastCalledWith({ q: 'night' })
  })
})
