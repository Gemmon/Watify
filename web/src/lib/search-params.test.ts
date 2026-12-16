import { describe, expect, it } from 'vitest'
import { parseBrowse, parseSearch } from './search-params'

describe('parseSearch', () => {
  it('reads text, key, sort and BPM (numbers or numeric strings)', () => {
    expect(
      parseSearch({
        q: 'night drive',
        genre: 'Electronic',
        key: 'A minor',
        bpm_min: '118',
        bpm_max: 138,
        sort: 'popular',
      }),
    ).toEqual({
      q: 'night drive',
      genre: 'Electronic',
      key: 'A minor',
      bpm_min: 118,
      bpm_max: 138,
      sort: 'popular',
    })
  })

  it('narrows or widens other BPM limits to 10 around their middle', () => {
    expect(parseSearch({ bpm_min: 100, bpm_max: 140 })).toEqual({ bpm_min: 110, bpm_max: 130 })
    expect(parseSearch({ bpm_min: 180 })).toEqual({ bpm_min: 170, bpm_max: 190 })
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
  it('keeps the limits of a BPM bucket as they are', () => {
    expect(parseBrowse({ bpm_min: 100, bpm_max: 140 })).toEqual({ bpm_min: 100, bpm_max: 140 })
    expect(parseBrowse({ bpm_min: 180 })).toEqual({ bpm_min: 180 })
  })

  it('keeps a style only with its genre, and only the browse sorts', () => {
    expect(parseBrowse({ style: 'Techno', sort: 'relevance' })).toEqual({})
    expect(parseBrowse({ genre: 'Electronic', style: 'Techno', sort: 'popular' })).toEqual({
      genre: 'Electronic',
      style: 'Techno',
      sort: 'popular',
    })
  })
})
