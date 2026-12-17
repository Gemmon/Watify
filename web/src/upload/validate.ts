import { formatNumber } from '../lib/format'
import { translate } from '../i18n'
/** Client-side checks before an upload starts (D-017); the API checks again after the PUT. */

export const MAX_AUDIO_BYTES = 200 * 1024 * 1024
export const MAX_COVER_BYTES = 10 * 1024 * 1024
export const COVER_TYPES = ['image/jpeg', 'image/png', 'image/webp'] as const

/** The media types the API accepts for the original (D-037). */
export function isAudioType(type: string): boolean {
  return type.startsWith('audio/') || ['application/ogg', 'video/mp4', 'video/webm'].includes(type)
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
export function checkAudioFile(file: { type: string; size: number }): string | null {
  if (!isAudioType(file.type)) return translate('validate.chooseAnAudioFileMp3WavFlac')
  if (file.size === 0) return translate('validate.thatFileIsEmpty')
  if (file.size > MAX_AUDIO_BYTES) {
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
