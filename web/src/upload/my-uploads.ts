import { translate } from '../i18n'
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
    return translate('myUploads.trackEditingIsUnavailableWhileUploadsAre')
  }
  return problemMessage(error)
}

const stateLabels: Record<TrackStatus, string> = {
  draft: 'myUploads.draft',
  uploaded: 'myUploads.waitingForProcessing',
  processing: 'myUploads.processing',
  ready: 'myUploads.readyToPublish',
  published: 'myUploads.published',
  rejected: 'myUploads.rejected',
  failed: 'myUploads.failed',
  held_for_review: 'myUploads.heldForReview',
  removed: 'myUploads.removed',
}

const reasons: Record<string, string> = {
  too_large: 'myUploads.theAudioFileExceedsTheUploadLimit',
  not_audio: 'myUploads.theFileCouldNotBeReadAs',
  too_long: 'myUploads.theAudioIsLongerThan20Minutes',
  processing_error: 'myUploads.watifyCouldNotFinishProcessingTheAudio',
  duplicate: 'myUploads.aModeratorWillReviewAPossibleDuplicate',
  removed_by_moderator: 'playlistGrid.removedByAModerator',
}

export function trackStatusLabel(status: string) {
  return Object.hasOwn(stateLabels, status) ? translate(stateLabels[status as TrackStatus]) : status
}

export function uploadState(track: Pick<Track, 'status'>, local?: ActiveDraft) {
  if (track.status === 'draft' && local) {
    if (local.error) return translate('myUploads.uploadNeedsAttention')
    if (local.saving) return translate('myUploads.savingUploadDetails')
    if (local.sending) return translate('myUploads.sendingAudio')
    if (local.queued) return translate('myUploads.queued')
    return translate('myUploads.audioSent')
  }
  return trackStatusLabel(track.status)
}

export function uploadReason({ status, status_reason }: Pick<Track, 'status' | 'status_reason'>) {
  if (
    status !== 'rejected' &&
    status !== 'failed' &&
    status !== 'held_for_review' &&
    status !== 'removed'
  )
    return null
  if (!status_reason) {
    return status === 'held_for_review'
      ? translate('myUploads.aModeratorWillReviewThisTrackBefore')
      : null
  }
  return Object.hasOwn(reasons, status_reason)
    ? translate(reasons[status_reason] ?? status_reason)
    : status_reason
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
