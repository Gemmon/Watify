import type { TrackStatus } from '../api/generated'

/** Statuses after which the track will not change by itself. */
const SETTLED: readonly TrackStatus[] = [
  'ready',
  'published',
  'rejected',
  'failed',
  'held_for_review',
  'removed',
]

export function isSettled(status: TrackStatus): boolean {
  return SETTLED.includes(status)
}

/** Wait before the next status check: 1 s, growing by half each time, never over 5 s. */
export function pollDelayMs(checks: number): number {
  return Math.min(5_000, Math.round(1_000 * 1.5 ** Math.max(0, checks)))
}

/** Stop checking after this long and say the analysis is taking a while. */
export const POLL_GIVE_UP_MS = 10 * 60 * 1000
