/** A problem the API sends when the caller has not accepted the current terms (D-009). */
export function isTermsProblem(error: unknown): boolean {
  return (
    typeof error === 'object' &&
    error !== null &&
    'type' in error &&
    typeof error.type === 'string' &&
    error.type.endsWith('/terms-not-accepted')
  )
}
