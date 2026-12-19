import { render, screen } from '@testing-library/react'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'
import { SOURCE_CODE_URL } from '../lib/links'
import { Footer } from './Footer'
import { Licenses } from './Licenses'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ to, children, className }: { to: string; children: ReactNode; className?: string }) => (
    <a href={to} className={className}>
      {children}
    </a>
  ),
  useLocation: () => false,
}))
vi.mock('../lib/session', () => ({ useSignedIn: () => true }))

describe('Footer', () => {
  it('links to the licenses page and to the source code', () => {
    render(<Footer />)
    expect(screen.getByRole('link', { name: 'Licenses' })).toHaveAttribute(
      'href',
      '/legal/licenses',
    )
    expect(screen.getByRole('link', { name: 'Source code' })).toHaveAttribute(
      'href',
      SOURCE_CODE_URL,
    )
    expect(SOURCE_CODE_URL).toBe('https://github.com/Gemmon/Watify')
  })
})

describe('Licenses', () => {
  it('names the licence, the models and the source repository', () => {
    render(<Licenses />)
    expect(screen.getByText(/GNU Affero General Public License, version 3 or later/)).toBeVisible()
    expect(screen.getAllByText(/CC BY-NC-SA 4\.0/).length).toBeGreaterThan(0)
    expect(screen.getByText('Essentia')).toBeInTheDocument()
    expect(screen.getAllByRole('link', { name: 'github.com/Gemmon/Watify' })[0]).toHaveAttribute(
      'href',
      SOURCE_CODE_URL,
    )
  })
})
