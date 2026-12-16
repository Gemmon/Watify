import { rangeAround, tempoOf } from './bpm-range'

export const SEARCH_SORTS = ['relevance', 'new', 'popular'] as const
export type SearchSort = (typeof SEARCH_SORTS)[number]

export interface SearchParams {
  q?: string
  genre?: string
  key?: string
  bpm_min?: number
  bpm_max?: number
  sort?: SearchSort
}

/** The router reads a numeric-looking value such as `2024` from the address as a number. */
function text(value: unknown): string | undefined {
  const asText = typeof value === 'number' ? String(value) : value
  return typeof asText === 'string' && asText.trim() ? asText : undefined
}

function bpm(value: unknown): number | undefined {
  const number = typeof value === 'string' ? Number(value) : value
  return typeof number === 'number' && Number.isFinite(number) && number >= 1 && number <= 400
    ? number
    : undefined
}

/** The filters as the address has them; anything unreadable is dropped. */
function readFilters(raw: Record<string, unknown>): SearchParams {
  const params: SearchParams = {}
  const q = text(raw.q)
  const genre = text(raw.genre)
  const key = text(raw.key)
  const min = bpm(raw.bpm_min)
  const max = bpm(raw.bpm_max)
  const sort = SEARCH_SORTS.find((name) => name === raw.sort)
  if (q) params.q = q
  if (genre) params.genre = genre
  if (key) params.key = key
  if (min !== undefined) params.bpm_min = min
  if (max !== undefined) params.bpm_max = max
  if (sort) params.sort = sort
  return params
}

/**
 * The address's query string as search filters. Limits of another width, from an older link,
 * become the range the tempo slider makes around their middle (D-067).
 */
export function parseSearch(raw: Record<string, unknown>): SearchParams {
  const params = readFilters(raw)
  const tempo = tempoOf(params.bpm_min, params.bpm_max)
  if (tempo === null) return params
  const { min, max } = rangeAround(tempo)
  return { ...params, bpm_min: min, bpm_max: max }
}

export type BrowseParams = Pick<SearchParams, 'genre' | 'bpm_min' | 'bpm_max'> & {
  style?: string
  sort?: 'new' | 'popular'
}

export function parseBrowse(raw: Record<string, unknown>): BrowseParams {
  const base = readFilters(raw)
  const params: BrowseParams = {}
  if (base.genre) params.genre = base.genre
  const style = text(raw.style)
  if (params.genre && style) params.style = style
  if (base.bpm_min !== undefined) params.bpm_min = base.bpm_min
  if (base.bpm_max !== undefined) params.bpm_max = base.bpm_max
  if (raw.sort === 'popular') params.sort = 'popular'
  return params
}
