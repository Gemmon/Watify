import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { GoogleButton } from './GoogleButton'

const api = vi.hoisted(() => ({ googleConfig: vi.fn() }))
vi.mock('../api/generated', () => api)

function renderButton() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <GoogleButton />
    </QueryClientProvider>,
  )
}

describe('GoogleButton', () => {
  beforeEach(() => {
    api.googleConfig.mockReset()
  })

  it('is a link to the API start path when Google sign-in is on', async () => {
    api.googleConfig.mockResolvedValue({ data: { enabled: true, server_client_id: 'x' } })
    renderButton()
    const link = await screen.findByRole('link', { name: 'Continue with Google' })
    expect(link).toHaveAttribute('href', '/api/auth/google/start')
  })

  it('shows nothing when Google sign-in is off', async () => {
    api.googleConfig.mockResolvedValue({ data: { enabled: false, server_client_id: null } })
    renderButton()
    await waitFor(() => {
      expect(api.googleConfig).toHaveBeenCalled()
    })
    expect(screen.queryByRole('link', { name: 'Continue with Google' })).toBeNull()
  })

  it('shows nothing when the config cannot be loaded', async () => {
    api.googleConfig.mockRejectedValue(new Error('offline'))
    renderButton()
    await waitFor(() => {
      expect(api.googleConfig).toHaveBeenCalled()
    })
    expect(screen.queryByRole('link', { name: 'Continue with Google' })).toBeNull()
  })
})
