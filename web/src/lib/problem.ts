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
    if (error.status === 429) return 'Too many attempts. Wait a moment and try again.'
    if (error.errors?.length) {
      return error.errors.map((issue) => issue.msg).join(' ')
    }
    return error.detail ?? error.title
  }
  return 'Could not reach Watify. Check your connection and try again.'
}
