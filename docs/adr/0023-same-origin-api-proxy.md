# D-023. Web reaches the API through a same-origin Cloudflare Pages Function

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)
- Amended: 2026-12-03 (PR #54 review): the Function forwards redirects unchanged, passes the client IP behind a shared secret, and lives in `web/functions` (D-031).

## Context

On free domains the web app lives on `*.pages.dev` and the API on `*.fly.dev`: different sites, so the refresh cookie would be a third-party cookie that Safari and Firefox block, and every call would need CORS.

## Decision

A Cloudflare Pages Function at `/api/*` (`web/functions/api/[[path]].ts`, D-031) forwards requests to the Fly API (`API_ORIGIN` env var), so the browser sees one origin. It forwards with `redirect: "manual"`, so redirects reach the client unchanged, and sends Cloudflare's `CF-Connecting-IP` as `X-Client-IP` together with the `PROXY_SHARED_SECRET` value as `X-Proxy-Secret`; the API trusts `X-Client-IP` for rate limits only when the secret matches in a constant-time compare, and otherwise uses the socket peer. The Android app uses the same `https://<pages-domain>/api` base URL (bearer tokens, no cookies). Uploads and audio still go directly to R2 with presigned URLs. If the team later buys a domain (`app.` and `api.` on one registrable domain), the proxy can be dropped.

## Reason

First-party cookies and no CORS at $0; the proxy only carries small JSON requests (Workers Free: 100k requests/day).

## Alternatives considered

- Buy a domain now (about $10/year)
- Tokens in localStorage (exposed to XSS)
- Cross-site cookies with CORS (blocked by browsers)

## Consequences

- The bucket CORS rule allows PUT from the Pages origin.
- Android also calls the API through the Pages domain, so moving the API to the VPS (D-006) changes only `API_ORIGIN` in the proxy and needs no app release; Workers Free (100k requests/day) covers web and Android at MVP scale. Wording aligned on 2026-11-22 after the docs-writer review (results/docs-writer.md, Disagreements and gaps).

## Sources

- [results/ops-researcher.md](../../results/ops-researcher.md)
- <https://developers.cloudflare.com/workers/platform/pricing/>
