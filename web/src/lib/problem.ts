import { i18n, translate } from '../i18n'
import type { Problem } from '../api/generated'

function isProblem(value: unknown): value is Problem {
  return (
    typeof value === 'object' &&
    value !== null &&
    'status' in value &&
    typeof value.status === 'number' &&
    'title' in value
  )
}

/** A sentence for the user from an API error (RFC 9457 problem) or a network failure. */
export function problemMessage(error: unknown): string {
  if (isProblem(error)) {
    const slug = error.type?.split('/').at(-1)
    if (slug && i18n.exists('errors.' + slug)) return translate('errors.' + slug)
    if (error.status === 429) return translate('errors.rateLimit')
    if (error.errors?.length) return error.errors.map((issue) => issue.msg).join(' ')
    return error.detail ?? error.title
  }
  return translate('errors.network')
}

/** The problem type URL of an API error, or null for anything else (a network failure). */
export function problemType(error: unknown): string | null {
  return isProblem(error) ? (error.type ?? null) : null
}

export function accountRestriction(error: unknown) {
  if (!isProblem(error) || error.type !== 'https://watify.app/problems/account-banned') return null
  return {
    until:
      typeof error.banned_until === 'string' && Number.isFinite(Date.parse(error.banned_until))
        ? error.banned_until
        : null,
    reason: typeof error.reason === 'string' ? error.reason : null,
  }
}
