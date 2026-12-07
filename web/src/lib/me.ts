import { useQuery } from '@tanstack/react-query'
import { getMe } from '../api/generated'
import { useCurrentUserId } from './current-user'

export const ME_KEY = ['me'] as const

/** The signed-in user's own profile (`GET /me`); disabled while signed out. */
export function useMe() {
  // Keyed by user id, so signing in as someone else never shows the previous profile.
  const userId = useCurrentUserId()
  return useQuery({
    queryKey: [...ME_KEY, userId],
    enabled: userId !== null,
    queryFn: async () => (await getMe({ throwOnError: true })).data,
  })
}
