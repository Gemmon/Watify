import { useEffect, useState } from 'react'

/** How long typing must pause before a search goes out: one request per pause, not per key. */
export const TYPING_PAUSE_MS = 300

/** The text once typing pauses, so a search is not sent for every letter. */
export function useSettled(text: string): string {
  const [settled, setSettled] = useState(text)
  useEffect(() => {
    const timer = window.setTimeout(() => {
      setSettled(text)
    }, TYPING_PAUSE_MS)
    return () => {
      window.clearTimeout(timer)
    }
  }, [text])
  return settled
}

/** The header's quick search opens no list below this many characters: one letter matches
 * nearly everything. */
export const QUICK_SEARCH_MIN_CHARS = 2
