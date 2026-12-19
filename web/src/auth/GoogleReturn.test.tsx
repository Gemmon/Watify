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
  Link: ({ children }: { children: React.ReactNode }) => <a href="/legal/terms">{children}</a>,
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

  it('does nothing without the marker', () => {
    setSession('token', 900)
    renderReturn()
    expect(replace).not.toHaveBeenCalled()
  })
})
