import type { Track, TrackStatus } from '../api/generated'
import { problemMessage } from '../lib/problem'
import { problemType, type ActiveDraft, type UploadHandoff } from './manager'
import { POLL_GIVE_UP_MS } from './poll'

export const myTracksKey = (owner: string | null) => ['me', 'tracks', owner]

export function uploadsToPoll<T extends Pick<Track, 'id' | 'status'>>(
  tracks: T[],
  {
    owner,
    drafts,
    handoffs,
    startedAt,
    now,
  }: {
    owner: string | null
    drafts: ActiveDraft[]
    handoffs: UploadHandoff[]
    startedAt: number
    now: number
  },
): T[] {
  if (owner === null || now - startedAt >= POLL_GIVE_UP_MS) return []
  const local = new Set(
    drafts
      .filter((draft) => draft.owner === owner && (draft.sending || draft.saving))
      .map((draft) => draft.id),
  )
  for (const handoff of handoffs) {
    if (handoff.owner === owner && now - handoff.at < POLL_GIVE_UP_MS) local.add(handoff.id)
  }
  return tracks.filter(
    ({ status, id }) =>
      status === 'uploaded' || status === 'processing' || (status === 'draft' && local.has(id)),
  )
}

export function trackEditError(error: unknown) {
  if (problemType(error, 'upload-banned')) {
    return 'Track editing is unavailable while uploads are banned for this account.'
  }
  return problemMessage(error)
}

const stateLabels: Record<TrackStatus, string> = {
  draft: 'Draft',
  uploaded: 'Waiting for processing',
  processing: 'Processing',
  ready: 'Ready to publish',
  published: 'Published',
  rejected: 'Rejected',
  failed: 'Failed',
  held_for_review: 'Held for review',
  removed: 'Removed',
}

const reasons: Record<string, string> = {
  too_large: 'The audio file exceeds the upload limit.',
  not_audio: 'The file could not be read as audio.',
  too_long: 'The audio is longer than 20 minutes.',
  processing_error: 'Watify could not finish processing the audio.',
  duplicate: 'A moderator will review a possible duplicate.',
}

export function uploadState(track: Pick<Track, 'status'>, local?: ActiveDraft) {
  if (track.status === 'draft' && local) {
    if (local.error) return 'Upload needs attention'
    if (local.saving) return 'Saving upload details…'
    if (local.sending) return 'Sending audio…'
    if (local.queued) return 'Queued'
    return 'Audio sent'
  }
  return stateLabels[track.status]
}

export function uploadReason({ status, status_reason }: Pick<Track, 'status' | 'status_reason'>) {
  if (status !== 'rejected' && status !== 'failed' && status !== 'held_for_review') return null
  if (!status_reason) {
    return status === 'held_for_review'
      ? 'A moderator will review this track before it can be published.'
      : null
  }
  return Object.hasOwn(reasons, status_reason) ? reasons[status_reason] : status_reason
}

export function trackActions(status: TrackStatus, managed: boolean) {
  return {
    edit: status !== 'removed' && status !== 'rejected' && !(managed && status === 'draft'),
    discard: status === 'draft',
    publish: status === 'ready',
    play: status === 'ready' || status === 'published',
  }
}

export function mergeUploads(
  tracks: Pick<Track, 'id'>[],
  drafts: ActiveDraft[],
  owner: string | null,
) {
  const active = new Map(
    drafts.filter((draft) => draft.owner === owner).map((draft) => [draft.id, draft]),
  )
  const ids = new Set(tracks.map(({ id }) => id))
  return { active, unlisted: [...active.values()].filter(({ id }) => !ids.has(id)) }
}
