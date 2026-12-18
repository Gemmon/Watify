import { useMutation, useQueryClient } from '@tanstack/react-query'
import { followUser, unfollowUser } from '../api/generated'
import { useProfile } from './queries'

/** Whether the caller follows `userId`, and the mutation that turns it around. */
export function useFollowToggle(userId: string) {
  const queryClient = useQueryClient()
  const profile = useProfile(userId)
  const following = profile.data?.followed_by_me ?? false
  const toggle = useMutation({
    mutationFn: async () => {
      if (following) await unfollowUser({ path: { user_id: userId }, throwOnError: true })
      else await followUser({ path: { user_id: userId }, throwOnError: true })
    },
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['user', userId] }),
        queryClient.invalidateQueries({ queryKey: ['feed'] }),
        queryClient.invalidateQueries({ queryKey: ['recs'] }),
      ])
    },
  })
  return { profile, following, toggle }
}
