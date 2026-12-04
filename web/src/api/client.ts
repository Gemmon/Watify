import { client } from './generated/client.gen'
import { currentAccessToken, refreshSession } from '../lib/session'

/** The browser always talks to /api (D-023): the Pages Function in production, Vite's proxy in dev. */
export const API_BASE = '/api'

const isAuthCall = (url: string) => new URL(url, location.origin).pathname.includes('/auth/')

export function configureApiClient() {
  client.setConfig({ baseUrl: API_BASE })

  // Attach the bearer token, refreshing it first when it is about to expire.
  client.interceptors.request.use(async (request) => {
    if (!isAuthCall(request.url)) {
      const token = await currentAccessToken()
      if (token) request.headers.set('Authorization', `Bearer ${token}`)
    }
    return request
  })

  // A 401 on a safe request means the token expired early: refresh once and repeat it.
  // Requests with a body are not repeated (their body is spent); the expiry check above
  // makes that case rare.
  client.interceptors.response.use(async (response, request) => {
    const safe = request.method === 'GET' || request.method === 'HEAD'
    if (response.status !== 401 || isAuthCall(request.url) || !safe) return response
    if (!(await refreshSession())) return response
    const token = await currentAccessToken()
    const headers = new Headers(request.headers)
    if (token) headers.set('Authorization', `Bearer ${token}`)
    return fetch(new Request(request.url, { method: request.method, headers }))
  })
}
