import { describe, expect, it } from 'vitest'
import { describeBpmRange } from './bpm-range'
import { parseBrowse, parseSearch } from './search-params'

describe('parseSearch', () => {
  it('reads text, key, sort and BPM (numbers or numeric strings)', () => {
    expect(
      parseSearch({
        q: 'night drive',
        genre: 'Electronic',
        key: 'A minor',
        bpm_min: '120',
        bpm_max: 140,
        sort: 'popular',
      }),
    ).toEqual({
      q: 'night drive',
      genre: 'Electronic',
      key: 'A minor',
      bpm_min: 120,
      bpm_max: 140,
      sort: 'popular',
    })
  })

  it('drops what it cannot read', () => {
    expect(
      parseSearch({ q: '  ', bpm_min: 'fast', bpm_max: 9999, sort: 'loudest', genre: {} }),
    ).toEqual({})
  })
})

it('keeps a numeric query as text', () => {
  expect(parseSearch({ q: 2024 })).toEqual({ q: '2024' })
})

describe('parseBrowse', () => {
  it('keeps a style only with its genre, and only the browse sorts', () => {
    expect(parseBrowse({ style: 'Techno', sort: 'relevance' })).toEqual({})
    expect(parseBrowse({ genre: 'Electronic', style: 'Techno', sort: 'popular' })).toEqual({
      genre: 'Electronic',
      style: 'Techno',
      sort: 'popular',
    })
  })
})

describe('describeBpmRange', () => {
  it('says what the sliders select', () => {
    expect(describeBpmRange(40, 220)).toBe('any BPM')
    expect(describeBpmRange(100, 140)).toBe('100 to 140 BPM')
    expect(describeBpmRange(100, 220)).toBe('100 BPM and up')
    expect(describeBpmRange(40, 90)).toBe('up to 90 BPM')
  })
})
