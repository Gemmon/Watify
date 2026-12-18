import { useQuery } from '@tanstack/react-query'
import { getUser, listMyLikes, listMyPlaylists } from '../api/generated'

type Page = { items: { track: { id: string } }[]; next_cursor?: string | null }

const LIKES_PAGE = 100
/** Pages of likes read to find out whether a track is liked (2,000 likes). */
const LIKES_MAX_PAGES = 20

/** Ids of the tracks the signed-in user liked (the track answer has no liked flag). */
export function useLikedIds() {
  return useQuery({
    queryKey: ['me', 'liked-ids'],
    queryFn: async () => {
      const ids = new Set<string>()
      let cursor: string | null = null
      for (let page = 0; page < LIKES_MAX_PAGES; page++) {
        const response = await listMyLikes({
          query: { limit: LIKES_PAGE, ...(cursor ? { cursor } : {}) },
          throwOnError: true,
        })
        const data: Page = response.data
        data.items.forEach((liked) => ids.add(liked.track.id))
        cursor = data.next_cursor ?? null
        if (!cursor) break
      }
      return ids
    },
  })
}

/** The signed-in user's playlists, newest first: the library, the side menu and "Add to
 * playlist" share this read, so a change shows in all of them. */
export function useMyPlaylists() {
  return useQuery({
    queryKey: ['me', 'playlists'],
    queryFn: async () =>
      (await listMyPlaylists({ query: { limit: 100 }, throwOnError: true })).data.items,
  })
}

/** The profile read the follow button and the profile page share. */
export function useProfile(userId: string) {
  return useQuery({
    queryKey: ['user', userId],
    queryFn: async () => (await getUser({ path: { user_id: userId }, throwOnError: true })).data,
  })
}
