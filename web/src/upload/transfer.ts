import { translate } from '../i18n'
import {
  renewTrackUpload,
  signTrackUploadParts,
  type UploadTarget,
  type UploadParts,
} from '../api/generated'
import { putFile, StorageRefusal } from './put'

export type UploadDraft = { track: { id: string }; upload?: UploadTarget | null }
export type CoverType = 'image/jpeg' | 'image/png' | 'image/webp'
export type Transfer = (options: {
  draft: UploadDraft
  file: File
  signal: AbortSignal
  progress: (loaded: number) => void
  retry: boolean
}) => Promise<void>

export function renew(draft: UploadDraft, file: File, signal: AbortSignal, cover?: File) {
  return renewTrackUpload({
    path: { track_id: draft.track.id },
    body: { content_type: file.type, cover_content_type: cover?.type as CoverType | undefined },
    signal,
    throwOnError: true,
  }).then(({ data }) => data)
}

export const sendSingle: Transfer = async ({ draft, file, signal, progress, retry }) => {
  const target = retry ? (await renew(draft, file, signal)).upload : draft.upload
  if (!target) throw new Error(translate('transfer.watifyDidNotReturnAnAudioUpload'))
  await putFile(target, file, progress, signal)
}

export function listUploadParts(id: string, signal: AbortSignal) {
  return signTrackUploadParts({
    path: { track_id: id },
    signal,
    throwOnError: true,
  }).then(({ data }) => data)
}

/** Ask for new part URLs when the ones in hand expire within this time: about one slow part. */
export const PART_URL_MARGIN_MS = 120_000

const expiresSoon = (plan: UploadParts) =>
  Date.parse(plan.expires_at) - Date.now() < PART_URL_MARGIN_MS

export async function sendMultipart(
  id: string,
  file: File,
  signal: AbortSignal,
  progress: (loaded: number) => void,
  listed?: UploadParts,
) {
  let plan = listed ?? (await listUploadParts(id, signal))
  const missingBytes = plan.missing.reduce((sum, part) => sum + part.size_bytes, 0)
  let sent = plan.size_bytes - missingBytes
  progress(sent)
  // Part URLs expire (`expires_at`); a slow upload outlives them, so list again before then.
  const done = new Set<number>()
  let refused = false
  for (;;) {
    const part = plan.missing.find(({ part_number }) => !done.has(part_number))
    if (!part) return
    if (expiresSoon(plan)) {
      plan = await listUploadParts(id, signal)
      if (!expiresSoon(plan)) continue
    }
    const slice = file.slice(part.offset, part.offset + part.size_bytes, file.type)
    try {
      await putFile(
        { url: part.url, headers: {} },
        slice,
        (loaded) => {
          progress(sent + loaded)
        },
        signal,
      )
    } catch (error) {
      // A 403 is most often a URL that expired during a stalled part: one new list, then retry.
      if (refused || !(error instanceof StorageRefusal) || error.status !== 403) throw error
      refused = true
      plan = await listUploadParts(id, signal)
      continue
    }
    refused = false
    done.add(part.part_number)
    sent += slice.size
  }
}
