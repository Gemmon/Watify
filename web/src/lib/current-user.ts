import { useSyncExternalStore } from 'react'
import { accessTokenNow, subscribeSession } from './session'

/** The `sub` claim of the in-memory access token (the user id), or null when unreadable. */
export function userIdFromToken(token: string | null): string | null {
  if (!token) return null
  try {
    const payload = token.split('.')[1]
    if (!payload) return null
    const json = atob(payload.replace(/-/g, '+').replace(/_/g, '/'))
    const claims: unknown = JSON.parse(json)
    if (typeof claims === 'object' && claims !== null && 'sub' in claims) {
      return typeof claims.sub === 'string' ? claims.sub : null
    }
    return null
  } catch {
    return null
  }
}

/** The signed-in user's id, so a screen can tell which items are theirs; null when signed out. */
export function useCurrentUserId(): string | null {
  return useSyncExternalStore(subscribeSession, () => userIdFromToken(accessTokenNow()))
}
