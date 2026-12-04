import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { client } from '../api/generated/client.gen'
import { isSignedIn, refreshSession, resetSessionForTests, restoreSession } from './session'

function tokens() {
  return new Response(
    JSON.stringify({ access_token: 'a1', token_type: 'bearer', expires_in: 900 }),
    { status: 200, headers: { 'content-type': 'application/json' } },
  )
}

describe('session', () => {
  beforeEach(() => {
    resetSessionForTests()
    client.setConfig({ baseUrl: 'http://localhost/api' })
  })
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('restores the session with one silent refresh', async () => {
    const fetchMock = vi.fn(() => Promise.resolve(tokens()))
    client.setConfig({ fetch: fetchMock })
    await Promise.all([restoreSession(), restoreSession(), refreshSession()])
    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(isSignedIn()).toBe(true)
  })

  it('stays signed out when the refresh is refused', async () => {
    client.setConfig({
      fetch: () =>
        Promise.resolve(
          new Response(JSON.stringify({ status: 401, title: 'Unauthorized' }), {
            status: 401,
            headers: { 'content-type': 'application/problem+json' },
          }),
        ),
    })
    await restoreSession()
    expect(isSignedIn()).toBe(false)
  })
})
