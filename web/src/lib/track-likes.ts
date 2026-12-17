import type { QueryClient, QueryFilters } from '@tanstack/react-query'

/** Query families whose responses can contain Track objects. */
export function trackQueries(trackId: string): QueryFilters {
  return {
    predicate: ({ queryKey: [kind, id, part] }) =>
      (kind === 'track' && id === trackId) ||
      (kind === 'me' && (id === 'likes' || id === 'tracks' || id === 'history')) ||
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

/** The queries to refetch after a like: the track and the user's own likes. Lists elsewhere
 * keep the count set by `setTrackLikes`; refetching them would log new recommendation
 * impressions and reshuffle shelves on every click. */
export const likeRefetchKeys = (trackId: string) =>
  [
    ['track', trackId],
    ['me', 'likes'],
  ] as const

function isPlainObject(value: object): value is Record<string, unknown> {
  const prototype: unknown = Object.getPrototypeOf(value)
  return prototype === Object.prototype || prototype === null
}

/** Update a track wherever it appears in the cached pages and their entry wrappers.
 * Anything without that track keeps its reference, so unrelated lists do not re-render. */
export function setTrackLikes(client: QueryClient, trackId: string, likes: number) {
  function update(value: unknown): unknown {
    if (value === null || typeof value !== 'object') return value
    if (Array.isArray(value)) {
      const next = value.map(update)
      return next.some((item, index) => item !== value[index]) ? next : value
    }
    if (!isPlainObject(value)) return value
    if (
      value.id === trackId &&
      typeof value.stats === 'object' &&
      value.stats !== null &&
      'likes' in value.stats
    ) {
      return value.stats.likes === likes ? value : { ...value, stats: { ...value.stats, likes } }
    }
    const updated = Object.entries(value).map(([key, item]) => [key, item, update(item)] as const)
    return updated.some(([, item, next]) => next !== item)
      ? Object.fromEntries(updated.map(([key, , next]) => [key, next]))
      : value
  }
  client.setQueriesData(trackQueries(trackId), update)
}

/** The like count of a cached copy of the track, or null when no cached response has it.
 * For a heart that shows no count of its own, such as the one in the player. */
export function cachedTrackLikes(client: QueryClient, trackId: string): number | null {
  let found: number | null = null
  function visit(value: unknown) {
    if (found !== null || value === null || typeof value !== 'object') return
    if (Array.isArray(value)) {
      value.forEach(visit)
      return
    }
    if (!isPlainObject(value)) return
    const stats = value.stats
    if (value.id === trackId && typeof stats === 'object' && stats !== null && 'likes' in stats) {
      if (typeof stats.likes === 'number') found = stats.likes
      return
    }
    Object.values(value).forEach(visit)
  }
  for (const [, data] of client.getQueriesData(trackQueries(trackId))) visit(data)
  return found
}
