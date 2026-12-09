import type { ReactNode } from 'react'

/**
 * A small Markdown renderer for the legal texts: headings, paragraphs, bullet and numbered
 * lists, quotes, tables, bold, italic, code and http(s) or mailto links. It builds React
 * elements, never HTML strings, so a text cannot inject markup.
 */

const INLINE = /(\*\*[^*]+\*\*|`[^`]+`|\[[^\]]+\]\([^)\s]+\)|\*[^*\s][^*]*\*)/g
const LINK = /^\[([^\]]+)\]\(([^)\s]+)\)$/
const BULLET = /^\s*[-*]\s+/
const NUMBERED = /^\s*\d+\.\s+/
const QUOTE = /^>\s?/
const BLOCK_START = /^(#{1,4}\s|\s*\||\s*[-*]\s|\s*\d+\.\s|>)/

function safeHref(href: string): string | null {
  return /^(https?:\/\/|mailto:)/i.test(href) ? href : null
}

function inline(text: string): ReactNode[] {
  return text.split(INLINE).map((part, index) => {
    if (part.startsWith('**') && part.endsWith('**') && part.length > 4) {
      return <strong key={index}>{part.slice(2, -2)}</strong>
    }
    if (part.startsWith('`') && part.endsWith('`') && part.length > 2) {
      return <code key={index}>{part.slice(1, -1)}</code>
    }
    const link = LINK.exec(part)
    if (link) {
      const href = safeHref(link[2] ?? '')
      return href ? (
        <a key={index} href={href} className="text-primary underline" rel="noopener noreferrer">
          {link[1]}
        </a>
      ) : (
        link[1]
      )
    }
    if (part.startsWith('*') && part.endsWith('*') && part.length > 2) {
      return <em key={index}>{part.slice(1, -1)}</em>
    }
    return part
  })
}

function cells(row: string): string[] {
  return row
    .trim()
    .replace(/^\||\|$/g, '')
    .split('|')
    .map((cell) => cell.trim())
}

export function Markdown({ source }: { source: string }) {
  const lines = source.replace(/\r\n/g, '\n').split('\n')
  const blocks: ReactNode[] = []
  let i = 0
  const line = () => lines[i] ?? ''
  while (i < lines.length) {
    const current = line()
    if (!current.trim()) {
      i += 1
      continue
    }
    const heading = /^(#{1,4})\s+(.*)$/.exec(current)
    if (heading) {
      const content = inline(heading[2] ?? '')
      blocks.push(
        heading[1] === '#' ? (
          <h1 key={blocks.length} className="text-2xl font-semibold">
            {content}
          </h1>
        ) : (
          <h2 key={blocks.length} className="mt-6 text-lg font-semibold">
            {content}
          </h2>
        ),
      )
      i += 1
      continue
    }
    if (/^\s*\|/.test(current)) {
      const rows: string[] = []
      while (i < lines.length && /^\s*\|/.test(line())) {
        rows.push(line())
        i += 1
      }
      const [head, , ...body] = rows
      blocks.push(
        <div key={blocks.length} className="mt-3 overflow-x-auto">
          <table className="w-full border-collapse text-left text-sm">
            <thead>
              <tr>
                {cells(head ?? '').map((cell, index) => (
                  <th key={index} className="border border-border px-2 py-1">
                    {inline(cell)}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {body.map((row, rowIndex) => (
                <tr key={rowIndex}>
                  {cells(row).map((cell, index) => (
                    <td key={index} className="border border-border px-2 py-1 align-top">
                      {inline(cell)}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>,
      )
      continue
    }
    if (BULLET.test(current) || NUMBERED.test(current)) {
      const ordered = NUMBERED.test(current)
      const pattern = ordered ? NUMBERED : BULLET
      const items: string[] = []
      while (i < lines.length && pattern.test(line())) {
        items.push(line().replace(pattern, ''))
        i += 1
      }
      const entries = items.map((item, index) => <li key={index}>{inline(item)}</li>)
      blocks.push(
        ordered ? (
          <ol key={blocks.length} className="mt-3 list-decimal space-y-1 pl-6">
            {entries}
          </ol>
        ) : (
          <ul key={blocks.length} className="mt-3 list-disc space-y-1 pl-6">
            {entries}
          </ul>
        ),
      )
      continue
    }
    if (QUOTE.test(current)) {
      const parts: string[] = []
      while (i < lines.length && QUOTE.test(line())) {
        parts.push(line().replace(QUOTE, ''))
        i += 1
      }
      blocks.push(
        <blockquote key={blocks.length} className="mt-3 border-l-4 border-border pl-4">
          {inline(parts.join(' '))}
        </blockquote>,
      )
      continue
    }
    const paragraph: string[] = []
    while (i < lines.length && line().trim() && !BLOCK_START.test(line())) {
      paragraph.push(line().trim())
      i += 1
    }
    if (paragraph.length === 0) {
      i += 1
      continue
    }
    blocks.push(
      <p key={blocks.length} className="mt-3">
        {inline(paragraph.join(' '))}
      </p>,
    )
  }
  return <div>{blocks}</div>
}
