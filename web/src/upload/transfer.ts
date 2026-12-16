import {
  renewTrackUpload,
  signTrackUploadParts,
  type UploadTarget,
  type UploadParts,
} from '../api/generated'
import { putFile } from './put'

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
  if (!target) throw new Error('Watify did not return an audio upload link.')
  await putFile(target, file, progress, signal)
}

export function listUploadParts(id: string, signal: AbortSignal) {
  return signTrackUploadParts({
    path: { track_id: id },
    signal,
    throwOnError: true,
  }).then(({ data }) => data)
}

export async function sendMultipart(
  id: string,
  file: File,
  signal: AbortSignal,
  progress: (loaded: number) => void,
  listed?: UploadParts,
) {
  const plan = listed ?? (await listUploadParts(id, signal))
  const missingBytes = plan.missing.reduce((sum, part) => sum + part.size_bytes, 0)
  let sent = plan.size_bytes - missingBytes
  progress(sent)
  for (const part of plan.missing) {
    const slice = file.slice(part.offset, part.offset + part.size_bytes)
    await putFile(
      { url: part.url, headers: {} },
      slice,
      (loaded) => {
        progress(sent + loaded)
      },
      signal,
    )
    sent += slice.size
  }
}
