import { useSyncExternalStore } from 'react'
import { logout as apiLogout, refreshTokens } from '../api/generated'

/**
 * The access token lives only in memory (D-022). The refresh token is an HttpOnly cookie
 * the browser sends to /api/auth/*; page scripts never see it. On load the session is
 * restored with one silent refresh.
 */

interface Session {
  accessToken: string
  /** Epoch milliseconds. */
  expiresAt: number
}

/** Refresh this long before the access token expires. */
const REFRESH_MARGIN_MS = 30_000

let session: Session | null = null
let restored: Promise<void> | null = null
let refreshing: Promise<boolean> | null = null
const listeners = new Set<() => void>()

function publish(next: Session | null) {
  session = next
  listeners.forEach((listener) => {
    listener()
  })
}

export function setSession(accessToken: string, expiresInSeconds: number) {
  publish({ accessToken, expiresAt: Date.now() + expiresInSeconds * 1000 })
}

export function clearSession() {
  publish(null)
}

export function isSignedIn(): boolean {
  return session !== null
}

export function subscribeSession(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

export function useSignedIn(): boolean {
  return useSyncExternalStore(subscribeSession, isSignedIn)
}

/**
 * Swap the refresh cookie for a new access token. Refresh tokens work once and a repeat
 * signs out the whole family (D-022), so concurrent callers share one request.
 */
export function refreshSession(): Promise<boolean> {
  refreshing ??= (async () => {
    try {
      const { data } = await refreshTokens()
      if (data) {
        setSession(data.access_token, data.expires_in)
        return true
      }
      clearSession()
      return false
    } catch {
      clearSession()
      return false
    } finally {
      refreshing = null
    }
  })()
  return refreshing
}

/** The first silent refresh, once per page load. Safe to await from any route. */
export function restoreSession(): Promise<void> {
  restored ??= refreshSession().then(() => undefined)
  return restored
}

/** A token that is valid now, refreshing first when it is about to expire. */
export async function currentAccessToken(): Promise<string | null> {
  if (session && session.expiresAt - Date.now() < REFRESH_MARGIN_MS) await refreshSession()
  return session?.accessToken ?? null
}

/**
 * The token as it is now, without a refresh: for `pagehide`, where nothing asynchronous
 * may run before the request leaves (D-046).
 */
export function accessTokenNow(): string | null {
  return session?.accessToken ?? null
}

const signOutListeners = new Set<() => Promise<void>>()

export function subscribeSignOut(listener: () => Promise<void>) {
  signOutListeners.add(listener)
  return () => {
    signOutListeners.delete(listener)
  }
}

export async function endSession() {
  const cleanups = Array.from(signOutListeners, (listener) => listener())
  clearSession()
  await Promise.allSettled(cleanups)
}

export async function signOut() {
  await Promise.all([endSession(), apiLogout()])
}

/** For tests: forget everything, as a fresh page load would. */
export function resetSessionForTests() {
  session = null
  restored = null
  refreshing = null
  listeners.clear()
  signOutListeners.clear()
}
