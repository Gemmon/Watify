import type { AnalysisStatus, TrackStatus } from '../api/generated'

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

/** Statuses in which the track can be played and its analysis results are shown. */
const PLAYABLE: readonly TrackStatus[] = ['ready', 'published']

/**
 * The analysis runs after the track is ready, as its own job (D-051): a ready or published
 * track whose analysis is still pending will change by itself, so keep checking it.
 */
export function isAnalysing(track: { status: TrackStatus; analysis_status: AnalysisStatus }) {
  return PLAYABLE.includes(track.status) && track.analysis_status === 'pending'
}

/** True while the track or its analysis is still on its way: keep polling. */
export function needsPolling(track: {
  status: TrackStatus
  analysis_status: AnalysisStatus
}): boolean {
  return !isSettled(track.status) || isAnalysing(track)
}

/** Wait before the next status check: 1 s, growing by half each time, never over 5 s. */
export function pollDelayMs(checks: number): number {
  return Math.min(5_000, Math.round(1_000 * 1.5 ** Math.max(0, checks)))
}

/** Stop checking after this long and say the processing or analysis is taking a while. */
export const POLL_GIVE_UP_MS = 10 * 60 * 1000
