import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { GoogleReturn } from './GoogleReturn'
import { resetSessionForTests, setSession } from '../lib/session'

const api = vi.hoisted(() => ({ currentTerms: vi.fn(), acceptTerms: vi.fn() }))
const replace = vi.hoisted(() => vi.fn())
vi.mock('../api/generated', () => api)
vi.mock('@tanstack/react-router', () => ({
  // Passes onClick on like the real Link does; jsdom cannot navigate, so the default is stopped.
  Link: ({ children, onClick }: { children: React.ReactNode; onClick?: () => void }) => (
    <a
      href="/legal/terms"
      onClick={(event) => {
        event.preventDefault()
        onClick?.()
      }}
    >
      {children}
    </a>
  ),
  useRouter: () => ({ history: { replace } }),
}))

function renderReturn() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <GoogleReturn />
    </QueryClientProvider>,
  )
}

describe('GoogleReturn', () => {
  beforeEach(() => {
    resetSessionForTests()
    replace.mockReset()
    api.currentTerms.mockReset().mockResolvedValue({ data: { version: '2026-12' } })
    api.acceptTerms.mockReset().mockResolvedValue({})
  })
  afterEach(() => {
    window.history.replaceState(null, '', '/')
  })

  it('takes the marker out of the address and shows nothing for a returning user', () => {
    setSession('token', 900)
    window.history.replaceState(null, '', '/library?google=signed-in&tab=a')
    renderReturn()
    expect(replace).toHaveBeenCalledWith('/library?tab=a')
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('asks a new account to accept the terms at once', async () => {
    setSession('token', 900)
    window.history.replaceState(null, '', '/?google=new-account')
    renderReturn()
    expect(replace).toHaveBeenCalledWith('/')
    await userEvent.click(await screen.findByRole('button', { name: 'Accept the terms' }))
    await waitFor(() => {
      expect(api.acceptTerms).toHaveBeenCalledWith({
        body: { terms_version: '2026-12' },
        throwOnError: true,
      })
    })
    await waitFor(() => {
      expect(screen.queryByRole('button', { name: 'Accept the terms' })).toBeNull()
    })
  })

  // The callback set the cookie, but the silent refresh on load did not make a session (the
  // cookie was blocked, the refresh failed, or an old address with the marker was opened).
  // Accepting the terms needs an access token, so the dialog must not open; the marker still goes.
  it('shows no terms dialog to a new account that is not signed in', () => {
    window.history.replaceState(null, '', '/?google=new-account')
    renderReturn()
    expect(replace).toHaveBeenCalledWith('/')
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(api.currentTerms).not.toHaveBeenCalled()
    expect(api.acceptTerms).not.toHaveBeenCalled()
  })

  // Closing without accepting is allowed: posting still answers `terms-not-accepted`, and every
  // posting surface shows the terms prompt again then.
  it('closes with the X without accepting the terms', async () => {
    setSession('token', 900)
    window.history.replaceState(null, '', '/?google=new-account')
    renderReturn()
    await screen.findByRole('button', { name: 'Accept the terms' })
    await userEvent.click(screen.getByRole('button', { name: 'Close window' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(api.acceptTerms).not.toHaveBeenCalled()
  })

  it('closes when the user opens the terms to read them', async () => {
    setSession('token', 900)
    window.history.replaceState(null, '', '/?google=new-account')
    renderReturn()
    await screen.findByRole('button', { name: 'Accept the terms' })
    await userEvent.click(screen.getByRole('link', { name: 'Terms of Use' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(api.acceptTerms).not.toHaveBeenCalled()
  })

  it('does nothing without the marker', () => {
    setSession('token', 900)
    renderReturn()
    expect(replace).not.toHaveBeenCalled()
  })
})
