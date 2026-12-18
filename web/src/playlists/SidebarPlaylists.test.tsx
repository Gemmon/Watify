import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Playlist } from '../api/generated'
import { SIDEBAR_PLAYLISTS, SidebarPlaylists } from './SidebarPlaylists'

const api = vi.hoisted(() => ({ listMyPlaylists: vi.fn() }))
vi.mock('../api/generated', () => api)
vi.mock('@tanstack/react-router', () => ({
  Link: ({
    children,
    to,
    params,
    className,
  }: {
    children: React.ReactNode
    to: string
    params?: { playlistId: string }
    className?: string
  }) => (
    <a href={params ? to.replace('$playlistId', params.playlistId) : to} className={className}>
      {children}
    </a>
  ),
}))

function playlist(n: number, extra: Partial<Playlist> = {}): Playlist {
  return {
    id: `p${String(n)}`,
    owner_id: 'u1',
    title: `Mix ${String(n)}`,
    visibility: 'public',
    removed: false,
    track_count: 0,
    created_at: '',
    updated_at: '',
    ...extra,
  }
}

function renderSidebar() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <SidebarPlaylists itemClass="" activeClass="" />
    </QueryClientProvider>,
  )
}

describe('side menu playlists', () => {
  beforeEach(() => {
    vi.resetAllMocks()
  })

  it('links each playlist and names the ones that are not public', async () => {
    api.listMyPlaylists.mockResolvedValue({
      data: {
        items: [
          playlist(1),
          playlist(2, { visibility: 'unlisted' }),
          playlist(3, { visibility: 'private' }),
          playlist(4, { removed: true }),
        ],
      },
    })
    renderSidebar()
    const section = await screen.findByRole('region', { name: 'Playlists' })
    const links = screen.getAllByRole('link')
    expect(links.map((link) => link.getAttribute('href'))).toEqual([
      '/playlists/p1',
      '/playlists/p2',
      '/playlists/p3',
    ])
    expect(section).toHaveTextContent('Mix 2, Link only')
    expect(section).toHaveTextContent('Mix 3, Private')
    expect(section).not.toHaveTextContent('Mix 4')
  })

  it('shows the newest few and links the library for the rest', async () => {
    const count = SIDEBAR_PLAYLISTS + 3
    api.listMyPlaylists.mockResolvedValue({
      data: { items: Array.from({ length: count }, (_, index) => playlist(index + 1)) },
    })
    renderSidebar()
    const more = await screen.findByRole('link', { name: `All playlists (${String(count)})` })
    expect(more).toHaveAttribute('href', '/library')
    expect(screen.getAllByRole('listitem')).toHaveLength(SIDEBAR_PLAYLISTS)
  })

  it('shows nothing without playlists', async () => {
    api.listMyPlaylists.mockResolvedValue({ data: { items: [] } })
    const { container } = renderSidebar()
    await vi.waitFor(() => {
      expect(api.listMyPlaylists).toHaveBeenCalled()
    })
    expect(container).toBeEmptyDOMElement()
  })
})
