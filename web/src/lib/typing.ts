import { useEffect, useState } from 'react'

/** How long typing must pause before a search goes out: one request per pause, not per key. */
export const TYPING_PAUSE_MS = 300

/** The value once it stops changing, so a search is not sent for every letter typed or every
 * step of a slider. */
export function useSettled<T extends string | number | null>(value: T): T {
  const [settled, setSettled] = useState(value)
  useEffect(() => {
    const timer = window.setTimeout(() => {
      setSettled(value)
    }, TYPING_PAUSE_MS)
    return () => {
      window.clearTimeout(timer)
    }
  }, [value])
  return settled
}

/** The header's quick search opens no list below this many characters: one letter matches
 * nearly everything. */
export const QUICK_SEARCH_MIN_CHARS = 2
