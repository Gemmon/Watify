import { describe, expect, it } from 'vitest'
import type { PlaylistEntry } from '../api/generated'
import { moveEntry } from './reorder'

const entry = (id: string, position: number) =>
  ({ position, added_at: '', track: { id } }) as unknown as PlaylistEntry

const data = {
  pageParams: [null, 'c'],
  pages: [{ items: [entry('a', 0), entry('b', 1)], next_cursor: 'c' }, { items: [entry('c', 3)] }],
}

const order = (result: typeof data) =>
  result.pages.map((page) => page.items.map((item) => `${item.track.id}${String(item.position)}`))

describe('moving a playlist entry', () => {
  it('shifts the entries between and keeps the stored positions in place', () => {
    expect(order(moveEntry(data, 2, 0))).toEqual([['c0', 'a1'], ['b3']])
    expect(order(moveEntry(data, 0, 1))).toEqual([['b0', 'a1'], ['c3']])
  })

  it('leaves the list alone for a move to the same place or out of range', () => {
    expect(moveEntry(data, 1, 1)).toBe(data)
    expect(moveEntry(data, 0, 5)).toBe(data)
  })
})
