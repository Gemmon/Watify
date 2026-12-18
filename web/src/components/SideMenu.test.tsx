import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactNode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { TaskView } from '../upload/manager'
import { SIGNAL_MS } from '../upload/upload-signal'
import { SideMenu } from './SideMenu'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ to, children, className }: { to: string; children: ReactNode; className?: string }) => (
    <a href={to} className={className}>
      {children}
    </a>
  ),
  useNavigate: () => vi.fn(),
}))
vi.mock('../lib/me', () => ({ useMe: () => ({ data: undefined }) }))
vi.mock('../lib/session', () => ({ signOut: vi.fn(), useSignedIn: () => true }))
vi.mock('../playlists/SidebarPlaylists', () => ({ SidebarPlaylists: () => null }))
vi.mock('../player/controller', () => ({ stopPlayback: vi.fn() }))
vi.mock('../player/store', () => ({ currentTrack: () => null, usePlayer: () => null }))
vi.mock('../upload/manager', async () => {
  const { create } = await import('zustand')
  return { useUpload: create(() => ({ tasks: [] as TaskView[] })) }
})
const { useUpload } = await import('../upload/manager')

const task = (changes: Partial<TaskView>): TaskView => ({
  id: 'a',
  name: 'a.wav',
  size: 100,
  title: 'a',
  started: true,
  queued: false,
  submitted: true,
  sending: true,
  saving: false,
  percent: 0,
  ...changes,
})
const ring = 'ring-2'

describe('the upload hint in the side menu', () => {
  beforeEach(() => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    useUpload.setState({ tasks: [task({})] })
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  const uploadLink = () => screen.getByRole('link', { name: 'Upload' })
  const menuButton = () => screen.getByRole('button', { name: /menu/ })

  it('rings the Upload entry and the menu button, and says it, for ten seconds', () => {
    render(<SideMenu />)
    expect(uploadLink()).not.toHaveClass(ring)
    expect(screen.getByRole('status')).toBeEmptyDOMElement()

    act(() => {
      useUpload.setState({ tasks: [task({ sending: false, closed: true, resultId: 't1' })] })
    })
    expect(uploadLink()).toHaveClass(ring)
    expect(menuButton()).toHaveClass(ring)
    expect(screen.getByRole('status')).toHaveTextContent('Upload sent')

    act(() => {
      vi.advanceTimersByTime(SIGNAL_MS)
    })
    expect(uploadLink()).not.toHaveClass(ring)
    expect(menuButton()).not.toHaveClass(ring)
    expect(screen.getByRole('status')).toBeEmptyDOMElement()
  })

  it('does not say sent for a file the server turned down', () => {
    render(<SideMenu />)
    act(() => {
      useUpload.setState({
        tasks: [task({ sending: false, closed: true, resultId: 't1', turnedDown: true })],
      })
    })
    expect(screen.getByRole('status')).toHaveTextContent('A file was turned down')
    expect(screen.getByRole('status')).not.toHaveTextContent(/sent/i)
  })

  it('leaves the ring to the Upload entry while the phone menu is open', async () => {
    const user = userEvent.setup({ advanceTimers: (ms) => vi.advanceTimersByTime(ms) })
    render(<SideMenu />)
    await user.click(menuButton())
    act(() => {
      useUpload.setState({ tasks: [task({ sending: false, error: new Error('offline') })] })
    })
    expect(uploadLink()).toHaveClass(ring)
    expect(menuButton()).not.toHaveClass(ring)
    expect(screen.getByRole('status')).toHaveTextContent('Upload needs attention')
  })
})
