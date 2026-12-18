import {
  completeTrackCover,
  createTrackCoverUpload,
  type CoverRequest,
  deleteTrackCover,
  type Track,
  type TrackStatus,
} from '../api/generated'
import { translate } from '../i18n'

/** States whose processed files exist, so the cover can change (D-088). */
export function canChangeCover(status: TrackStatus) {
  return status === 'ready' || status === 'published' || status === 'held_for_review'
}

/** States the owner may delete from the track menu; a draft is discarded from My uploads. */
export function canDelete(status: TrackStatus) {
  return canChangeCover(status) || status === 'failed'
}

/** A cover change picked in the editor; it is sent only with "Save changes" (#122). */
export type CoverChange = { kind: 'replace'; file: File; preview: string } | { kind: 'remove' }

const COVER_TYPES = ['image/jpeg', 'image/png', 'image/webp']
const MAX_COVER_BYTES = 10 * 1024 * 1024
export const COVER_ACCEPT = COVER_TYPES.join(',')

/** A problem with a cover, before or after it is sent, worded for the person. */
export class CoverError extends Error {}

/** Why this file cannot be a cover, or null when it can. */
export function coverProblem(file: File): string | null {
  if (!COVER_TYPES.includes(file.type)) return translate('trackManage.pickAnImage')
  if (file.size > MAX_COVER_BYTES) return translate('trackManage.imageTooLarge')
  return null
}

/**
 * Sends a picked cover change. A new image goes to its upload URL, then the server is asked to
 * use it and answers the track, which says `cover_processing` while the worker resizes it.
 */
export async function sendCoverChange(trackId: string, change: CoverChange): Promise<Track | null> {
  if (change.kind === 'remove') {
    await deleteTrackCover({ path: { track_id: trackId }, throwOnError: true })
    return null
  }
  const target = (
    await createTrackCoverUpload({
      path: { track_id: trackId },
      // `coverProblem` let only these types through when the file was picked.
      body: { content_type: change.file.type as CoverRequest['content_type'] },
      throwOnError: true,
    })
  ).data
  const sent = await fetch(target.url, {
    method: target.method,
    headers: target.headers,
    body: change.file,
  })
  if (!sent.ok) throw new CoverError(translate('trackManage.imageNotSent'))
  return (await completeTrackCover({ path: { track_id: trackId }, throwOnError: true })).data
}
