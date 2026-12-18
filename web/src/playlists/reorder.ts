import type { InfiniteData } from '@tanstack/react-query'
import type { PlaylistEntry } from '../api/generated'

/**
 * The entry at `from` moved to `to` (indexes in the loaded list), as the server will order it
 * (D-052): the entries between shift by one. The stored positions stay where they were, so
 * the moved entry takes the position of the one it lands on; the next fetch brings the
 * server's numbers.
 */
export function moveEntry<Page extends { items: PlaylistEntry[] }, Param>(
  data: InfiniteData<Page, Param>,
  from: number,
  to: number,
): InfiniteData<Page, Param> {
  const items = data.pages.flatMap((page) => page.items)
  if (from === to || !items[from] || !items[to]) return data
  const positions = items.map((entry) => entry.position)
  const moved = [...items]
  const [entry] = moved.splice(from, 1)
  if (!entry) return data
  moved.splice(to, 0, entry)
  const renumbered = moved.map((item, index) => ({ ...item, position: positions[index] ?? 0 }))
  let start = 0
  return {
    ...data,
    pages: data.pages.map((page) => {
      const items = renumbered.slice(start, start + page.items.length)
      start += page.items.length
      return { ...page, items }
    }),
  }
}
