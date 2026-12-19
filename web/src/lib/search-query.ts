import { infiniteQueryOptions } from '@tanstack/react-query'
import { search as searchApi } from '../api/generated'
import type { SearchParams } from './search-params'

const PAGE_SIZE = 20

/** Search results page by page: the search page and a playlist's "Add tracks" share this read.
 * Without a phrase or filter the answer is the newest tracks. */
export function searchQuery(params: SearchParams) {
  return infiniteQueryOptions({
    queryKey: ['search', params],
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam }) =>
      (
        await searchApi({
          query: {
            ...params,
            limit: PAGE_SIZE,
            ...(pageParam ? { cursor: pageParam } : {}),
          },
          throwOnError: true,
        })
      ).data,
    getNextPageParam: (page) => page.tracks.next_cursor ?? null,
  })
}
