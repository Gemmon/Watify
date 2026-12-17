import { currentLanguage } from '../i18n'

export function formatDate(value: string | Date, options?: Intl.DateTimeFormatOptions): string {
  return new Intl.DateTimeFormat(currentLanguage(), options).format(new Date(value))
}

export const dateTimeOptions = {
  year: 'numeric',
  month: 'numeric',
  day: 'numeric',
  hour: 'numeric',
  minute: 'numeric',
  second: 'numeric',
} as const

export function formatNumber(value: number, options?: Intl.NumberFormatOptions): string {
  return new Intl.NumberFormat(currentLanguage(), options).format(value)
}

/** Clock notation for the player and track lengths. */
export function formatDuration(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000))
  const hours = Math.floor(total / 3600)
  const minutes = Math.floor((total % 3600) / 60)
  const seconds = total % 60
  const pad = { minimumIntegerDigits: 2, useGrouping: false } as const
  const plain = { useGrouping: false } as const
  return hours > 0
    ? [formatNumber(hours, plain), formatNumber(minutes, pad), formatNumber(seconds, pad)].join(':')
    : [formatNumber(minutes, plain), formatNumber(seconds, pad)].join(':')
}
