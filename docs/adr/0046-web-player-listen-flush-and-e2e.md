# D-046. Web player: listen events flushed with a keepalive fetch, player e2e in Chrome

- Status: accepted
- Date: 2026-12-04
- Decided by: user at review (2026-12-04), on the worker's proposal
- Log: [decisions log](../decisions-log.md)

## Context

#31 builds the persistent web player. Its listen events (D-021, D-042) must not be lost when the tab closes, and the issue names `navigator.sendBeacon` on `pagehide` with `reason = close`. `POST /listens` needs the bearer token, and the web app keeps the access token in memory only (D-022) and sends it as an `Authorization` header. `sendBeacon` cannot set request headers, so a beacon would reach the API unauthenticated and be refused.

The player streams AAC `.m4a` (D-018). The Chromium build Playwright downloads leaves out proprietary codecs, AAC among them, so it cannot play the stream the Done-when test needs.

## Decision

- The player queues `start` and `end` events and sends them through the generated client in batches of up to 100, one second after the last event; a batch that fails on the network or with a 5xx goes back to the queue and is sent again ten seconds later. On `pagehide` it ends the open listen with `reason = close` and sends everything still queued (plus any batch in flight, which an unload may cancel; the API drops duplicates by `client_event_id`) in one `fetch(..., { keepalive: true })` with the `Authorization` header, read synchronously from memory. No backend change.
- Logging out first ends the open listen with `reason = stop` and sends it, then signs out.
- The player's Playwright test runs in Google Chrome (`channel: 'chrome'`, preinstalled on GitHub's ubuntu runners), and the other e2e tests stay on Playwright's Chromium. CI's `web-e2e` job also starts SeaweedFS and the worker with ffmpeg, so the test uploads and transcodes its own tracks through the API.

## Reason

A keepalive fetch survives the page unload like a beacon, has the same 64 KB budget (100 events fit with room to spare), and can carry the bearer header, so it needs no new way to authenticate. Running the player test in Chrome tests the real stream format instead of a test-only one.

## Alternatives

- `sendBeacon` with the token in the body or the query string: a second way to authenticate in the API, and a token in a URL ends up in logs.
- `sendBeacon` authenticated by the refresh cookie: the cookie is scoped to `/api/auth` (D-022), and widening it weakens that scope.
- A test-only stream in a free codec (Opus or MP3) for the e2e: Chromium would play it, but the test would no longer check the format users get.

## Consequences

- If the access token has already expired when the page hides, the API refuses the last batch with 401; the nightly job closes the open `start` (D-042), so only the listened milliseconds of that last play are lost.
