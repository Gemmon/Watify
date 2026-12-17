/** Client-side checks before an upload starts (D-017); the API checks again after the PUT. */

export const MAX_AUDIO_BYTES = 200 * 1024 * 1024
export const MAX_AUDIO_SECONDS = 20 * 60
export const MAX_COVER_BYTES = 10 * 1024 * 1024
export const COVER_TYPES = ['image/jpeg', 'image/png', 'image/webp'] as const

/** The media types the API accepts for the original (D-037). */
export function isAudioType(type: string): boolean {
  return type.startsWith('audio/') || ['application/ogg', 'video/mp4', 'video/webm'].includes(type)
}

function pcmType(name: string) {
  if (/\.wav(e)?$/i.test(name)) return 'audio/wav'
  if (/\.aif(f|c)?$/i.test(name)) return 'audio/aiff'
}

export function mayPrepareAudio(file: File) {
  return (
    Boolean(pcmType(file.name)) ||
    /^audio\/(?:x-)?(?:wav|wave|vnd\.wave|pn-wav|aiff|aifc)$/.test(file.type)
  )
}

/** Some platforms have no configured MIME type for WAV and AIFF files. */
export function withPcmType(file: File) {
  const type = pcmType(file.name)
  if (!type || (file.type && file.type !== 'application/octet-stream')) return file
  return new File([file], file.name, { type, lastModified: file.lastModified })
}

export function formatBytes(bytes: number): string {
  if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
  return `${String(Math.max(1, Math.round(bytes / 1024)))} KB`
}

/** A sentence when the file cannot be uploaded, or null when it can. */
export function checkAudioFile(
  file: { type: string; size: number },
  { checkSize = true } = {},
): string | null {
  if (!isAudioType(file.type)) return 'Choose an audio file (MP3, WAV, FLAC, AAC, OGG and so on).'
  if (file.size === 0) return 'That file is empty.'
  if (checkSize && file.size > MAX_AUDIO_BYTES) {
    return `That file is ${formatBytes(file.size)}; the limit is 200 MB.`
  }
  return null
}

export function checkCoverFile(file: { type: string; size: number }): string | null {
  if (!(COVER_TYPES as readonly string[]).includes(file.type)) {
    return 'The cover must be a JPEG, PNG or WebP image.'
  }
  if (file.size > MAX_COVER_BYTES) return 'The cover must be 10 MB or smaller.'
  return null
}
