const compact = new Intl.NumberFormat('en', {
  notation: 'compact',
  maximumFractionDigits: 1,
})
const full = new Intl.NumberFormat('en')

export function formatCompactCount(count: number): string {
  return compact.format(count).replace('K', 'k')
}

export function formatTrackCount(count: number, unit: 'play' | 'like'): string {
  return `${full.format(count)} ${unit}${count === 1 ? '' : 's'}`
}
