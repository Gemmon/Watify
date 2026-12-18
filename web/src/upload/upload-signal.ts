import { useEffect, useRef, useState } from 'react'
import { translate as t } from '../i18n'
import { formatNumber } from '../lib/format'
import { useUpload, type TaskView } from './manager'

/**
 * A change in the state of the uploads that the "Upload" menu entry hints at (D-095). Progress
 * alone is not one: the numbers are on `/upload` and `/uploads`.
 */
export type UploadChange =
  | { kind: 'started' }
  | { kind: 'attention' }
  | { kind: 'turnedDown'; count: number }
  | { kind: 'sent'; count: number }

/** How long the menu entry keeps its ring after a change. */
export const SIGNAL_MS = 10_000

const turnedDown = (row: TaskView) => Boolean(row.refusal) || Boolean(row.turnedDown)
const sent = (row: TaskView) => Boolean(row.closed && row.resultId && !turnedDown(row))

/**
 * What changed between two states of the upload store, the most pressing first. Closed rows stay
 * in the store until a new upload clears them, so `announced` names the rows already said to be
 * sent: "sent" counts only the batch that has just finished.
 */
export function uploadChange(
  before: TaskView[],
  after: TaskView[],
  announced: ReadonlySet<string> = new Set(),
): UploadChange | null {
  const previous = new Map(before.map((row) => [row.id, row]))
  // Rows that were open and are closed now. A file refused when picked arrives closed: the form
  // shows that one itself.
  const closedNow = after.filter((row) => {
    const was = previous.get(row.id)
    return Boolean(row.closed && was && !was.closed)
  })
  const failedNow = after.some((row) => {
    const was = previous.get(row.id)
    return Boolean(was && !was.error && row.error)
  })
  // Closed without a track and without a refusal: the draft expired, the file must be picked again.
  const lostNow = closedNow.some((row) => !row.resultId && !turnedDown(row))
  if (failedNow || lostNow) return { kind: 'attention' }
  const refusedNow = closedNow.filter(turnedDown).length
  if (refusedNow) return { kind: 'turnedDown', count: refusedNow }
  const batchDone = after.every((row) => row.closed || Boolean(row.error) || !row.submitted)
  if (batchDone && closedNow.some(sent)) {
    return {
      kind: 'sent',
      count: after.filter((row) => sent(row) && !announced.has(row.id)).length,
    }
  }
  if (after.some((row) => row.sending) && !before.some((row) => row.sending)) {
    return { kind: 'started' }
  }
  return null
}

/** The words for a screen reader. A file turned down is never "sent". */
export function announcement(change: UploadChange) {
  switch (change.kind) {
    case 'started':
      return t('uploadIndicator.uploadStarted')
    case 'attention':
      return t('uploadIndicator.uploadNeedsAttention')
    case 'turnedDown':
      return t('uploadIndicator.filesTurnedDown', {
        count: change.count,
        number: formatNumber(change.count),
      })
    case 'sent':
      return t('uploadIndicator.uploadsSent', {
        count: change.count,
        number: formatNumber(change.count),
      })
  }
}

/** The latest change for {@link SIGNAL_MS}, then null. A new change starts the time again. */
export function useUploadSignal(): UploadChange | null {
  const [change, setChange] = useState<UploadChange | null>(null)
  const announced = useRef(new Set<string>())
  useEffect(() => {
    let timer: ReturnType<typeof setTimeout> | undefined
    const unsubscribe = useUpload.subscribe((state, previous) => {
      const next = uploadChange(previous.tasks, state.tasks, announced.current)
      if (!next) return
      if (next.kind === 'sent') {
        for (const row of state.tasks) if (sent(row)) announced.current.add(row.id)
      }
      clearTimeout(timer)
      setChange(next)
      timer = setTimeout(() => {
        setChange(null)
      }, SIGNAL_MS)
    })
    return () => {
      unsubscribe()
      clearTimeout(timer)
    }
  }, [])
  return change
}
