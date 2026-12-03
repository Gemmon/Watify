/**
 * Same-origin API proxy (D-023): the browser calls /api/* on the Pages domain and this
 * function forwards the request to API_ORIGIN without the /api prefix, so the refresh
 * cookie stays first-party and no CORS is needed.
 *
 * - Redirects are passed back to the client, never followed here: a followed redirect
 *   would pull audio from object storage through this function (D-023 allows small JSON
 *   only) and would break the Google sign-in callback.
 * - Cookies and Set-Cookie pass through unchanged.
 * - Cloudflare's ray id becomes X-Request-ID when the client sent none, so one id
 *   follows the request into the API logs.
 * - Client IP forwarding for rate limits is decided with #14 (needs a shared secret).
 */

interface Env {
  API_ORIGIN: string
}

const PROBLEM_HEADERS = { 'content-type': 'application/problem+json' }

export const onRequest: PagesFunction<Env> = async ({ request, env }) => {
  const url = new URL(request.url)
  const target = new URL(url.pathname.replace(/^\/api(?=\/|$)/, '') || '/', env.API_ORIGIN)
  target.search = url.search

  const headers = new Headers(request.headers)
  headers.delete('host')
  headers.set('x-forwarded-host', url.host)
  headers.set('x-forwarded-proto', url.protocol.replace(':', ''))
  const ray = request.headers.get('cf-ray')
  if (ray && !headers.has('x-request-id')) headers.set('x-request-id', ray)

  const hasBody = request.method !== 'GET' && request.method !== 'HEAD'
  try {
    return await fetch(target, {
      method: request.method,
      headers,
      body: hasBody ? request.body : null,
      redirect: 'manual',
    })
  } catch {
    const body = {
      type: 'about:blank',
      title: 'Bad Gateway',
      status: 502,
      detail: 'The API did not answer.',
      instance: url.pathname,
    }
    return new Response(JSON.stringify(body), { status: 502, headers: PROBLEM_HEADERS })
  }
}
