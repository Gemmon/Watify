import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ReportButton } from './ReportDialog'

const api = vi.hoisted(() => ({ createReport: vi.fn() }))
vi.mock('../api/generated', () => api)

function renderButton() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <ReportButton targetType="playlist" targetId="p1" />
    </QueryClientProvider>,
  )
}

describe('ReportButton', () => {
  beforeEach(() => {
    api.createReport.mockReset()
  })

  it('opens a labelled dialog, offers copyright for a playlist and sends the report', async () => {
    api.createReport.mockResolvedValue({ data: {} })
    renderButton()
    await userEvent.click(screen.getByRole('button', { name: 'Report' }))
    expect(screen.getByRole('dialog', { name: 'Report this playlist' })).toBeInTheDocument()
    await userEvent.selectOptions(
      screen.getByLabelText('Why are you reporting it?'),
      'Copyright infringement',
    )
    await userEvent.click(screen.getByRole('button', { name: 'Send report' }))
    await waitFor(() => {
      expect(api.createReport).toHaveBeenCalledWith(
        expect.objectContaining({
          body: { target_type: 'playlist', target_id: 'p1', reason: 'copyright', details: null },
        }),
      )
    })
    expect(await screen.findByRole('status')).toHaveTextContent('A moderator will look')
  })

  it('closes on Cancel', async () => {
    renderButton()
    await userEvent.click(screen.getByRole('button', { name: 'Report' }))
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('dialog')).toBeNull()
  })
})
