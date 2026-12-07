import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { client } from '../api/generated/client.gen'
import type { ListenBatch } from '../api/generated'
import { clearSession, resetSessionForTests, setSession } from '../lib/session'
import {
  flushListens,
  flushOnPageHide,
  queueEnd,
  queueStart,
  resetListensForTests,
} from './listens'

function accepted() {
  return new Response(JSON.stringify({ accepted: 1, duplicates: 0, ignored: 0 }), {
    status: 200,
    headers: { 'content-type': 'application/json' },
  })
}

async function bodyOf(request: RequestInfo | URL | RequestInit | undefined): Promise<ListenBatch> {
  if (request instanceof Request) return (await request.json()) as ListenBatch
  const body = typeof request === 'object' && 'body' in request ? request.body : null
  if (typeof body !== 'string') throw new Error('expected a JSON string body')
  return JSON.parse(body) as ListenBatch
}

describe('listen events', () => {
  beforeEach(() => {
    resetSessionForTests()
    resetListensForTests()
    client.setConfig({ baseUrl: 'http://localhost/api' })
    setSession('token-1', 900)
  })
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  it('sends start and end events in one batch with fresh ids', async () => {
    const fetchMock = vi.fn<typeof fetch>(() => Promise.resolve(accepted()))
    client.setConfig({ fetch: fetchMock })
    queueStart({ trackId: 't1', source: 'playlist', positionMs: 0 })
    queueEnd({
      trackId: 't1',
      source: 'playlist',
      positionMs: 12_345.6,
      listenedMs: 12_000.4,
      reason: 'skip',
    })
    await flushListens()

    expect(fetchMock).toHaveBeenCalledTimes(1)
    const request = fetchMock.mock.calls[0]?.[0]
    expect(request instanceof Request ? request.url : undefined).toBe(
      'http://localhost/api/listens',
    )
    const { events } = await bodyOf(request)
    expect(events.map((e) => e.event)).toEqual(['start', 'end'])
    expect(events[1]).toMatchObject({ listened_ms: 12_000, position_ms: 12_346, reason: 'skip' })
    expect(events[0]?.listened_ms).toBeUndefined()
    expect(new Set(events.map((e) => e.client_event_id)).size).toBe(2)
  })

  it('keeps a batch the server failed on and sends it again', async () => {
    vi.useFakeTimers()
    const fetchMock = vi
      .fn<typeof fetch>(() => Promise.resolve(accepted()))
      .mockResolvedValueOnce(new Response('', { status: 503 }))
    client.setConfig({ fetch: fetchMock })
    queueStart({ trackId: 't1', source: 'track', positionMs: 0 })
    await flushListens()
    await flushListens()
    expect(fetchMock).toHaveBeenCalledTimes(2)
    const first = await bodyOf(fetchMock.mock.calls[0]?.[0])
    const second = await bodyOf(fetchMock.mock.calls[1]?.[0])
    expect(second.events[0]?.client_event_id).toBe(first.events[0]?.client_event_id)
  })

  it('records nothing when signed out', async () => {
    const fetchMock = vi.fn(() => Promise.resolve(accepted()))
    client.setConfig({ fetch: fetchMock })
    clearSession()
    queueStart({ trackId: 't1', source: 'track', positionMs: 0 })
    await flushListens()
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('flushes on pagehide with a keepalive request that carries the bearer token', async () => {
    const fetchMock = vi.fn<typeof fetch>(() => Promise.resolve(accepted()))
    vi.stubGlobal('fetch', fetchMock)
    queueEnd({
      trackId: 't1',
      source: 'track',
      positionMs: 5_000,
      listenedMs: 5_000,
      reason: 'close',
    })
    flushOnPageHide()

    expect(fetchMock).toHaveBeenCalledTimes(1)
    const [url, init] = fetchMock.mock.calls[0] ?? []
    expect(url).toBe('/api/listens')
    expect(init?.keepalive).toBe(true)
    expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer token-1')
    const { events } = await bodyOf(init)
    expect(events[0]).toMatchObject({ event: 'end', reason: 'close', listened_ms: 5_000 })

    flushOnPageHide()
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })
})
