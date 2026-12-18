import { formatNumber } from '../lib/format'
import { translate } from '../i18n'
import { MAX_AUDIO_BYTES } from './limits'
/** Client-side checks before an upload starts (D-017); the API checks again after the PUT. */

export { MAX_AUDIO_BYTES, MAX_AUDIO_SECONDS } from './limits'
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
  if (bytes >= 1024 * 1024)
    return translate('validate.megabytes', {
      value: formatNumber(bytes / (1024 * 1024), {
        minimumFractionDigits: 1,
        maximumFractionDigits: 1,
      }),
    })
  return translate('validate.kilobytes', {
    value: formatNumber(Math.max(1, Math.round(bytes / 1024))),
  })
}

/** A sentence when the file cannot be uploaded, or null when it can. */
export function checkAudioFile(
  file: { type: string; size: number },
  { checkSize = true } = {},
): string | null {
  if (!isAudioType(file.type)) return translate('validate.chooseAnAudioFileMp3WavFlac')
  if (file.size === 0) return translate('validate.thatFileIsEmpty')
  if (checkSize && file.size > MAX_AUDIO_BYTES) {
    return translate('validate.fileTooLarge', { value: formatBytes(file.size) })
  }
  return null
}

export function checkCoverFile(file: { type: string; size: number }): string | null {
  if (!(COVER_TYPES as readonly string[]).includes(file.type)) {
    return translate('validate.theCoverMustBeAJpegPng')
  }
  if (file.size > MAX_COVER_BYTES) return translate('validate.theCoverMustBe10MbOr')
  return null
}
