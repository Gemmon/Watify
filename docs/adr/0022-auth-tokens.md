# D-022. Auth tokens: short JWT access token, rotating refresh token

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)
- Amended: 2026-12-03 (PR #54 review): a request with `X-Client: android` takes the refresh token only from the JSON body; a cookie-bearing request never gets the token in a body.

## Context

Two clients (SPA, Android) and own accounts (D-010).

## Decision

Access token: JWT (HS256 with key id, 15 minutes) sent as a Bearer header. Refresh token: random 256-bit value, stored hashed, valid 30 days, rotated on every use with reuse detection (reuse revokes the whole token family). Web keeps the access token in memory and the refresh token in an HttpOnly, Secure, SameSite=Strict cookie scoped to `/api/auth` (same-origin through D-023). Android stores tokens in DataStore encrypted with a Keystore-backed key. A request with `X-Client: android` takes the refresh token only from the JSON body and the API ignores any cookie on it; a request that carries the refresh cookie never gets the refresh token in a response body. Passwords hashed with argon2id; login, register and reset are rate-limited.

## Reason

Standard, stateless for most requests, revocable through refresh tokens, and no token is readable by page JavaScript on the web.

## Alternatives considered

- Server-side sessions only (harder for Android)
- Long-lived JWTs (not revocable)
- Hosted auth provider (vendor lock-in)

## Consequences

- Signing keys are environment secrets with a rotation procedure documented in operations docs.

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
