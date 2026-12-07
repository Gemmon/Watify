import { describe, expect, it } from 'vitest'
import { formatBpm } from './bpm'

describe('formatBpm', () => {
  it('drops a zero decimal and keeps one', () => {
    expect(formatBpm(120)).toBe('120')
    expect(formatBpm(120.04)).toBe('120')
    expect(formatBpm(64.5)).toBe('64.5')
    expect(formatBpm(127.96)).toBe('128')
  })
})
