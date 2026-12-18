import { currentLanguage, translate } from '../i18n'
/** Listening history (#112, D-068): entries grouped by the listener's local day. */

export interface DayGroup<T> {
  /** Local date as YYYY-MM-DD, unique per group. */
  key: string
  label: string
  entries: T[]
}

function dayKey(date: Date): string {
  const month = String(date.getMonth() + 1).padStart(2, '0')
  const day = String(date.getDate()).padStart(2, '0')
  return `${String(date.getFullYear())}-${month}-${day}`
}

/** "Today", "Yesterday", or the date, with the year only when it is not this year. */
export function dayLabel(date: Date, now: Date, locale?: string): string {
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1)
  if (dayKey(date) === dayKey(now)) return translate('history.today')
  if (dayKey(date) === dayKey(yesterday)) return translate('history.yesterday')
  return date.toLocaleDateString(locale ?? currentLanguage(), {
    weekday: 'long',
    day: 'numeric',
    month: 'long',
    ...(date.getFullYear() === now.getFullYear() ? {} : { year: 'numeric' }),
  })
}

/** Groups entries, already newest first, by local day; the order within a day is kept. */
export function groupByDay<T extends { played_at: string }>(
  entries: T[],
  now: Date = new Date(),
  locale?: string,
): DayGroup<T>[] {
  const groups: DayGroup<T>[] = []
  for (const entry of entries) {
    const date = new Date(entry.played_at)
    const key = dayKey(date)
    const last = groups.at(-1)
    if (last?.key === key) last.entries.push(entry)
    else groups.push({ key, label: dayLabel(date, now, locale), entries: [entry] })
  }
  return groups
}

/** The local time of day of a listen, like 14:05. */
export function timeOfDay(playedAt: string, locale?: string): string {
  return new Date(playedAt).toLocaleTimeString(locale ?? currentLanguage(), {
    hour: '2-digit',
    minute: '2-digit',
  })
}
