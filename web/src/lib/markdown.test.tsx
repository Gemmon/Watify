import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { Markdown } from './markdown'

describe('Markdown', () => {
  it('renders headings, lists, tables and safe links', () => {
    render(
      <Markdown
        source={[
          '# Title',
          '',
          'Some **bold** text and [a link](https://example.com).',
          '',
          '- one',
          '- two',
          '',
          '| A | B |',
          '|---|---|',
          '| 1 | 2 |',
        ].join('\n')}
      />,
    )
    expect(screen.getByRole('heading', { level: 1, name: 'Title' })).toBeInTheDocument()
    expect(screen.getByText('bold').tagName).toBe('STRONG')
    expect(screen.getByRole('link', { name: 'a link' })).toHaveAttribute(
      'href',
      'https://example.com',
    )
    expect(screen.getAllByRole('listitem')).toHaveLength(2)
    expect(screen.getByRole('columnheader', { name: 'A' })).toBeInTheDocument()
    expect(screen.getByRole('cell', { name: '2' })).toBeInTheDocument()
  })

  it('does not turn a javascript: link into a link, nor raw HTML into elements', () => {
    render(<Markdown source={'[x](javascript:alert(1)) <b>raw</b>'} />)
    expect(screen.queryByRole('link')).toBeNull()
    expect(screen.getByText(/<b>raw<\/b>/)).toBeInTheDocument()
  })
})
