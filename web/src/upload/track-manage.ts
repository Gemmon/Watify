import type { TrackStatus } from '../api/generated'

/** States whose processed files exist, so the cover can change (D-088). */
export function canChangeCover(status: TrackStatus) {
  return status === 'ready' || status === 'published' || status === 'held_for_review'
}

/** States the owner may delete from the track menu; a draft is discarded from My uploads. */
export function canDelete(status: TrackStatus) {
  return canChangeCover(status) || status === 'failed'
}
