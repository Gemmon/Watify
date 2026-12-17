import type { QueryClient, QueryFilters } from '@tanstack/react-query'

/** Query families whose responses can contain Track objects. */
export function trackQueries(trackId: string): QueryFilters {
  return {
    predicate: ({ queryKey: [kind, id, part] }) =>
      (kind === 'track' && id === trackId) ||
      (kind === 'me' && (id === 'likes' || id === 'tracks')) ||
      (kind === 'playlist' && part === 'tracks') ||
      kind === 'browse' ||
      kind === 'browse-new' ||
      kind === 'feed' ||
      kind === 'recs' ||
      kind === 'search' ||
      kind === 'similar' ||
      kind === 'user-tracks',
  }
}

/** Update a track wherever it appears in the cached pages and their entry wrappers. */
export function setTrackLikes(client: QueryClient, trackId: string, likes: number) {
  function update(value: unknown): unknown {
    if (value === null || typeof value !== 'object') return value
    if (
      'id' in value &&
      value.id === trackId &&
      'stats' in value &&
      typeof value.stats === 'object' &&
      value.stats !== null &&
      'likes' in value.stats
    ) {
      return { ...value, stats: { ...value.stats, likes } }
    }
    if (Array.isArray(value)) return value.map(update)
    return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, update(item)]))
  }
  client.setQueriesData(trackQueries(trackId), update)
}
