import { API_BASE } from '../api/client'
import { recordListens, type EndReason, type ListenEvent } from '../api/generated'
import { accessTokenNow, isSignedIn } from '../lib/session'

/**
 * Listen events (D-021, D-042): one `start` and one `end` per play, queued here and sent
 * in batches to `POST /listens`. Every event has its own `client_event_id`, so sending an
 * event twice is harmless: the API stores it once.
 *
 * On `pagehide` whatever is left goes out with `fetch(..., { keepalive: true })`, which,
 * unlike `navigator.sendBeacon`, can carry the bearer token (D-046).
 */

/** The API takes at most this many events per request (watify.domain.listens.MAX_BATCH). */
export const MAX_BATCH = 100
const FLUSH_DELAY_MS = 1_000
const RETRY_DELAY_MS = 10_000

const pending: ListenEvent[] = []
/** Sent and not yet answered: resent on pagehide, since an unload may cancel the request. */
let inFlight: ListenEvent[] = []
let timer: ReturnType<typeof setTimeout> | null = null

export interface ListenStart {
  trackId: string
  source: string
  positionMs: number
}

export interface ListenEnd extends ListenStart {
  listenedMs: number
  reason: EndReason
}

function schedule(delay: number) {
  if (timer !== null) return
  timer = setTimeout(() => {
    timer = null
    void flushListens()
  }, delay)
}

function push(event: ListenEvent) {
  pending.push(event)
  schedule(FLUSH_DELAY_MS)
}

function base(trackId: string, source: string, positionMs: number) {
  return {
    client_event_id: crypto.randomUUID(),
    track_id: trackId,
    source,
    position_ms: Math.max(0, Math.round(positionMs)),
    occurred_at: new Date().toISOString(),
  }
}

export function queueStart({ trackId, source, positionMs }: ListenStart) {
  if (!isSignedIn()) return
  push({ ...base(trackId, source, positionMs), event: 'start' })
}

export function queueEnd({ trackId, source, positionMs, listenedMs, reason }: ListenEnd) {
  if (!isSignedIn()) return
  push({
    ...base(trackId, source, positionMs),
    event: 'end',
    listened_ms: Math.max(0, Math.round(listenedMs)),
    reason,
  })
}

/** Send everything queued now. A failed batch goes back to the queue and is retried. */
export async function flushListens(): Promise<void> {
  if (timer !== null) {
    clearTimeout(timer)
    timer = null
  }
  while (pending.length > 0) {
    if (!isSignedIn()) {
      pending.length = 0
      return
    }
    const batch = pending.splice(0, MAX_BATCH)
    inFlight = batch
    try {
      const { response } = await recordListens({ body: { events: batch } })
      // 4xx: the batch itself is wrong (or the session is gone); sending it again won't help.
      const status = response?.status ?? 0
      if (status === 0 || status >= 500) throw new Error(`listens: HTTP ${String(status)}`)
    } catch {
      pending.unshift(...batch)
      schedule(RETRY_DELAY_MS)
      return
    } finally {
      inFlight = []
    }
  }
}

/**
 * The page is going away: send what is left in one keepalive request. Synchronous on
 * purpose: nothing awaited here would be sure to run.
 */
export function flushOnPageHide() {
  if (timer !== null) {
    clearTimeout(timer)
    timer = null
  }
  const token = accessTokenNow()
  const events = [...inFlight, ...pending].slice(0, MAX_BATCH)
  pending.length = 0
  if (!token || events.length === 0) return
  void fetch(`${API_BASE}/listens`, {
    method: 'POST',
    keepalive: true,
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
    body: JSON.stringify({ events }),
  }).catch(() => undefined)
}

/** For tests: forget every queued event. */
export function resetListensForTests() {
  pending.length = 0
  inFlight = []
  if (timer !== null) clearTimeout(timer)
  timer = null
}
