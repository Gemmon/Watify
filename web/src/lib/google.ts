import { API_BASE } from '../api/client'

/** The codes the API puts in `/login?google_error=<code>` when Google sign-in fails. */
const ERROR_KEYS = {
  cancelled: 'google.errorCancelled',
  expired: 'google.errorExpired',
  failed: 'google.errorFailed',
  email_not_verified: 'google.errorEmailNotVerified',
  // D-101: Google does not run this mailbox, so it cannot vouch for the address today.
  email_not_authoritative: 'google.errorEmailNotAuthoritative',
  banned: 'google.errorBanned',
  unavailable: 'google.errorUnavailable',
  rate_limited: 'google.errorRateLimited',
} as const

type GoogleErrorKey = (typeof ERROR_KEYS)[keyof typeof ERROR_KEYS]

/**
 * The message key for a `google_error` code. The wording is generic on purpose: it never says
 * whether an account exists. An unknown code reads as a plain failure.
 */
export function googleErrorKey(code: string): GoogleErrorKey {
  return Object.hasOwn(ERROR_KEYS, code)
    ? ERROR_KEYS[code as keyof typeof ERROR_KEYS]
    : ERROR_KEYS.failed
}

/** What the API adds to the page it returns to after a successful Google sign-in. */
export type GoogleReturn = 'signed-in' | 'new-account'

export function parseGoogleReturn(value: string | null): GoogleReturn | null {
  return value === 'signed-in' || value === 'new-account' ? value : null
}

/**
 * A full-page navigation, not a fetch: Google's consent page needs the whole window. `next`
 * is a path on this site to come back to; the API ignores anything else.
 */
export function googleStartHref(next?: string): string {
  const base = `${API_BASE}/auth/google/start`
  return next?.startsWith('/') ? `${base}?next=${encodeURIComponent(next)}` : base
}
