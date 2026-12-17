import { currentLanguage, translate } from '../i18n'
import { formatNumber } from './format'

export function formatCompactCount(count: number): string {
  const number = formatNumber(count, { notation: 'compact', maximumFractionDigits: 1 })
  return currentLanguage() === 'en' ? number.replace('K', 'k') : number
}

export function formatTrackCount(count: number, unit: 'play' | 'like', compact = false): string {
  return translate('trackCounts.' + unit, {
    count,
    number: compact ? formatCompactCount(count) : formatNumber(count),
  })
}
