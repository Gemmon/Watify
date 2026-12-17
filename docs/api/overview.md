# API overview

The Watify API is one FastAPI service (D-002) used by the web SPA and the Android app. This page sets the conventions every endpoint follows and lists the endpoints the plan and the issues define. The generated OpenAPI document, `backend/openapi.json` (created by #4), is the source of truth once it exists; this page is the map.

- Status: initial version, 2026-11-22, from [plan.md § 2, § 4 to § 10](../../plan.md) and the issue bodies in [the approved split](../plan/issues.md).
- Related: [architecture overview](../architecture/overview.md), [data model](../architecture/data-model.md), [functional requirements](../requirements/functional.md).

## Conventions

### Transport and base URL

| Client | Base URL | Why | Source |
|---|---|---|---|
| Web SPA | `/api` on the Pages origin, forwarded by the Pages Function to `API_ORIGIN` | First-party refresh cookie and no CORS on free domains | D-023, #30 |
| Android | `https://<pages-domain>/api` through the same Pages Function proxy as the web (`prod`), `http://10.0.2.2:8000` (`dev`, cleartext only there) | No cookie needed; the refresh token travels in the JSON body | D-023, #35 |
| Local web dev | Vite dev proxy `/api` to the `api` service | Same shape as production | plan.md § 11, #30 |

Paths below are written as the API sees them (`/auth/login`); the web calls them under `/api` (`/api/auth/login`). The deployed health check `/api/healthz` reaching the API's `/healthz` (#2, #47) implies the proxy strips the `/api` prefix; #30 confirms it.

REST over JSON (`application/json`), UTF-8, ids are UUIDv7 strings (#6), timestamps ISO 8601 with offset.

### Authentication

| Item | Rule | Source |
|---|---|---|
| Access token | JWT, HS256 with a `kid` header, 15-minute lifetime, sent as `Authorization: Bearer <token>` | D-022, #14 |
| Signing keys | From the `JWT_SIGNING_KEYS` environment secret; the `kid` allows rotation (procedure in [deployment](../operations/deployment.md)) | D-022, #49 |
| Refresh token on the web | HttpOnly, Secure, SameSite=Strict cookie with `Path=/api/auth`; never visible to JavaScript | D-022, D-023 |
| Refresh token on Android | With `X-Client: android` the API reads the refresh token only from the JSON body and ignores any cookie; a request that carries the refresh cookie never gets a refresh token in a response body, so web JavaScript cannot obtain one by adding the header; stored in encrypted DataStore | D-022, #14, #35 |
| Rotation | Every `POST /auth/refresh` returns a new refresh token; replaying a used one revokes its family | D-022 |
| Google, web | Authorization code with PKCE; state, nonce and PKCE verifier in a short-lived signed cookie, HttpOnly, Secure, `SameSite=Lax`, `Path=/api/auth/google` (Lax: Google's callback is a cross-site top-level navigation that drops Strict cookies) | D-010, #15 |
| Google, Android | Credential Manager ID token posted to `/auth/google/token`, verified with google-auth against the web and Android client ids | D-025, #15 |
| Google account linking | A Google identity links to an existing account only if that account's email is already verified; an unverified existing account is taken over: password cleared, every refresh-token family revoked, email marked verified. A Google email whose hash is in `banned_identities` is refused | D-010, D-029, #15 |
| Client IP | The Pages Function sends `CF-Connecting-IP` as `X-Client-IP` together with `X-Proxy-Secret` (`PROXY_SHARED_SECRET`); the API uses `X-Client-IP` only when the secret matches (constant-time compare), otherwise the socket peer; rate limits key on this IP | D-023, #14 |
| Terms gate | Upload and comment endpoints refuse users without an acceptance of the current terms version | D-029, #27 |
| Account ban or suspension | After password verification, login returns 403 `account-banned` with `banned_until` (timestamp or null) and a plain-text `reason` or null. Expiry lifts on authentication or with the daily job. | D-083, #116 |
| Upload ban | Creating, editing, completing and publishing a track answer 403 `upload-banned` for an account with three upheld copyright strikes | D-029, D-043, D-075, #26 |

### Errors

Every error is RFC 9457 `application/problem+json` (plan.md § 2, #4). Example:

```json
{
  "type": "about:blank",
  "title": "Too Many Requests",
  "status": 429,
  "detail": "Too many login attempts. Try again later.",
  "instance": "/auth/login"
}
```

The `type` URIs, any extension members (for example a request id) and the status code chosen for each validation rule are defined in #4; only 401, 403 and 429 are fixed by the issues so far. Auth errors stay generic so they never reveal whether an email has an account (plan.md § 6). Stack traces never reach clients.

### Pagination

Every list that can grow uses keyset (cursor) pagination with one shared `Page[T]` response model (plan.md § 2, #4): the client passes the opaque cursor from the previous page and the API returns the next page plus the next cursor, or none at the end. Offsets are not used. Field names (`items`, `next_cursor` or similar) are fixed in #4.

### Idempotency

| Operation | Mechanism | Source |
|---|---|---|
| Listen events | Each event carries a `client_event_id`; a resent batch adds nothing | plan.md § 7, #18 |
| Upload complete | A retry after success returns the same state and queues no second job | #9 |
| Account deletion | `accounts.delete_account` can run twice with the same end state (the second run answers `gone`) | #16, D-059 |
| Likes, follows, blocks | `PUT` and `DELETE` on a sub-resource, naturally idempotent | #18, #20, #26 |
| Worker tasks | Every task is idempotent and retried with backoff | D-015, #5 |

### Rate limits

Rate-limited endpoints answer HTTP 429 with a problem+json body. An in-process limiter is enough while one API machine runs; revisit on the VPS (plan.md § 2).

| Endpoint group | Keyed by | Source |
|---|---|---|
| Register, login, refresh, password forgot and reset | Client IP (see Authentication) and email | plan.md § 6, D-022, #14 |
| Comment posting | User | plan.md § 7, #21 |
| Track creation | User, as a daily upload quota (default 20) | plan.md § 4, #9 |

The numeric limits (other than the upload quota) and whether a `Retry-After` header is sent are not decided yet.

### OpenAPI export and generated clients

| Step | Command or tool | Source |
|---|---|---|
| Export | `uv run python -m watify.export_openapi` writes a stable, sorted `backend/openapi.json` | plan.md § 2, #4 |
| Drift check | CI fails when `backend/openapi.json` is stale | plan.md § 2, #45 |
| Web client | openapi-ts (hey-api) via `pnpm gen:api` from `../backend/openapi.json`; CI fails when stale | D-024, #30 |
| Android client | openapi-generator (`kotlin`, `jvm-retrofit2`, `kotlinx_serialization`) Gradle task from `../backend/openapi.json` | D-025, #35 |
| Rule | Every API change regenerates `openapi.json` and both clients in the same PR; generated clients are never edited by hand | AGENTS.md, D-012 |

### Versioning and breaking changes

- No URL version prefix is decided; the API is versioned by the commit SHA it reports in `X-Release` (plan.md § 2).
- An oasdiff check compares a pushed branch's `openapi.json` with main's and fails on a breaking change such as a removed response field (#41, D-063).
- Changes are additive first (expand), and removals come one release later (contract), the same rule as database migrations ([AGENTS.md](../../AGENTS.md)).
- Open: Android builds in the field lag behind the API; how long a removed field must survive for old app versions is not decided.

## Endpoint catalogue

Auth column: **Public** (no token), **User** (valid access token), **Owner** (user who owns the resource), **Admin** (admin role), **Refresh** (refresh cookie or body), **Secret** (shared-secret header), **Private** (worker, reachable only through Flycast).

### Health

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| GET | `/healthz` | Process is up; carries `X-Release` | Public | #4 |
| GET | `/readyz` | Database reachable (`SELECT 1`) | Public | #4 |

### Auth

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| POST | `/auth/register` | Create an account with terms acceptance, send verification email | Public | #14 |
| POST | `/auth/verify` | Confirm the email with the signed token | Public | #14 |
| POST | `/auth/login` | Email and password login; returns access token and refresh token | Public | #14 |
| POST | `/auth/refresh` | Rotate the refresh token, return a new access token | Refresh | #14 |
| POST | `/auth/logout` | Revoke the refresh token | Refresh | #14 |
| POST | `/auth/password/forgot` | Send a reset link (same response for unknown emails) | Public | #14 |
| POST | `/auth/password/reset` | Set a new password with the reset token | Public | #14 |
| POST | `/auth/email/confirm` | Confirm a new email address with the token from the link sent to it | Public | #16 |
| GET | `/auth/google/start` | Start the web Google flow (PKCE, state, nonce) | Public | #15 |
| GET | `/auth/google/callback` | Finish the web Google flow, set the refresh cookie, redirect to the app | Public | #15 |
| POST | `/auth/google/token` | Android: exchange a Credential Manager ID token for Watify tokens | Public | #15 |

### Me: profile, account, export, personal lists

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| GET | `/me` | Own profile with a presigned avatar link | User | #16 |
| PATCH | `/me` | Update display name, bio, avatar (`avatar_id` from `POST /me/avatar`; `null` clears) | User | #16 |
| POST | `/me/avatar` | Presigned PUT URL for a new avatar image | User | #16 |
| POST | `/me/email` | Ask to change the email (password); a link goes to the new address, 202 | User | #16 |
| POST | `/me/password` | Change the password (current password); signs out everywhere, returns new tokens | User | #16 |
| DELETE | `/me` | Delete the account (password); closes it and enqueues `accounts.delete_account`, 202 | User (banned too) | #16 |
| GET | `/me/export` | Personal data as JSON, with the listening history (D-059) | User | #16 |
| GET | `/account-deletion` | What deletion removes and keeps, for the public deletion page (static) | Public | #16 |
| GET | `/me/onboarding-genres` | The caller's onboarding genres, in taxonomy order (empty until picked) | User | #25 |
| PUT | `/me/onboarding-genres` | Replace the onboarding genres: at least 3 different top-level genres, else 422 (D-058) | User | #25 |
| GET | `/me/likes` | Liked tracks | User | #18 |
| GET | `/me/history` | Listening history: one entry per started listen, repeats in a row folded, newest first, last 180 days (D-069) | User | #112 |
| GET | `/me/feed` | New uploads of followed users, keyset paginated | User | #20 |
| GET | `/me/recommendations?shelf=&limit=` | Shelves `for_you` (taste kNN, followed uploads, popular in onboarding genres, blended, MMR), `because_you_listened` (neighbours of the last completed track, named in `because`), `popular_in_genres`; never own, hidden, blocked, recently played or liked tracks; at most 2 per uploader; `limit` 1 to 50, default 20; logged in `rec_impressions` (D-058) | User | #25 |

### Tracks and uploads

Every response with a `Track`, including upload responses and list items, includes
`stats` with integer `likes` and `plays` and a nullable `updated_at` timestamp.
Counts follow the track's existing visibility rules and are the same for everyone who
can see it. Missing stats read as zero. Likes change immediately on a new like, an
unlike or account erasure. Blocks and bans leave counts intact. Plays reflect the
nightly recount, and `updated_at` is null until a recount time is recorded (D-084).

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| POST | `/tracks` | Create a draft; returns a presigned PUT for the original and optionally the cover. With `publish_when_ready` (default `false`) the worker publishes the track once it is ready (D-082). With `details_pending` nobody finishes the upload until a PATCH clears it (D-075) | User (terms, quota, not upload-banned) | #9 |
| POST | `/tracks/multipart` | Create a draft whose original is sent in parts: the fields of `POST /tracks` and the exact `size_bytes`; answers no link for the whole file, `upload-parts` gives them (D-076) | User (terms, not upload-banned) | U8 |
| POST | `/tracks/{id}/complete` | Check the object, set `uploaded`, enqueue `process_track`. Optional: the server does the same within a few minutes of the last byte (D-074) | Owner | #9 |
| POST | `/tracks/{id}/renew-upload` | New presigned PUTs for the same draft, also for a cover not asked for before; not counted by the quota; 410 once the draft is 24 hours old (D-075) | Owner | U6 |
| POST | `/tracks/{id}/upload-parts` | List received parts and sign PUTs for missing parts, with byte offsets and sizes. 409 for a finished or single-PUT draft, 410 after 24 hours (D-076) | Owner (terms, not upload-banned) | U8 |
| DELETE | `/tracks/{id}` | Discard a draft and what was sent for it; 409 in any other state; five in 24 hours are free, further ones count towards the quota (D-075) | Owner | U6 |
| GET | `/me/tracks?status=&cursor=&limit=` | Page of the caller's retained tracks, including private and unpublished ones, by `created_at DESC, id DESC`. Optional status filter. Owner-visible `status_reason` can explain rejected, failed or held tracks. Invalid cursor: 400; invalid status or limit: 422 | Signed-in user | #108 |
| GET | `/me/upload-quota` | `limit`, `used`, `remaining` and `resets_at` of the caller's rolling 24-hour upload quota, counted as `POST /tracks` counts it, free discards included (D-080) | User | #114 |
| GET | `/tracks/{id}` | Status, metadata, `analysis_status` (`pending`, `done`, `failed`; D-051) and analysis, presigned cover and peaks URLs | User (visibility rules) | #9, #86 |
| PATCH | `/tracks/{id}` | Change title, description, tags, visibility or `publish_when_ready`, or clear `details_pending`; 409 for a rejected or removed track (D-075) | Owner (terms, not upload-banned) | U6 |
| POST | `/tracks/{id}/publish` | Move a `ready` track to `published` | Owner | #9 |
| GET | `/tracks/{id}/stream` | JSON `{url, expires_at}`: a 1-hour presigned GET of `stream.m4a`; no redirect, so an `<audio>` element can use the URL and audio never passes through the proxy | User (visibility helper: published, visibility allows the caller, no block either way; owners always) | #10 |
| PUT | `/tracks/{id}/overrides` | Correct genre, style, BPM, or apply ×2 and ÷2 | Owner | #23 |
| GET | `/tracks/{id}/similar?limit=` | More like this: nearest neighbours of the track's embedding, MMR-diversified, at most 2 per uploader, never the caller's own tracks (D-050); logged as `more_like_this` impressions for a signed-in caller (D-058) | User (visibility rules) | #24, #25 |
| GET | `/tracks?genre=&style=&bpm_min=&bpm_max=&sort=` | Browse published tracks; sort `new` or `popular` | User | #23 |

### Browse and search

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| GET | `/genres` | 15 top-level genres with styles and counts (cached) | User | #23 |
| GET | `/search?q=&genre=&style=&bpm_min=&bpm_max=&key=&sort=&cursor=&limit=` | Published public tracks (word match plus typo-tolerant trigram match, filters on the effective genre, style, BPM and key) and a users section on the first page; sort `relevance`, `new` or `popular`; keyset cursor; see [search](../architecture/search.md) | User (a token is optional; blocks apply when sent) | #22 |

### Likes and listens

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| PUT | `/tracks/{id}/like` | Like; queues a taste refresh (D-058) | User | #18, #25 |
| DELETE | `/tracks/{id}/like` | Unlike; queues a taste refresh (D-058) | User | #18, #25 |
| POST | `/listens` | Listen events `start` and `end` (with `client_event_id`, position_ms, source, occurred_at; `end` adds listened_ms); no periodic progress events; a batch with a completed or skipped listen queues a taste refresh, and a play from a shelf carries `source` `recs:<shelf>`, its click (D-058) | User | #18, #25 |

### Playlists

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| POST, GET, PATCH, DELETE | `/playlists`, `/playlists/{id}` | Create, read, rename, delete; visibility public or private | User; changes Owner | #19 |
| POST | `/playlists/{id}/tracks` | Add a track | Owner | #19 |
| DELETE | `/playlists/{id}/tracks/{position}` | Remove the track at a position | Owner | #19 |
| POST | `/playlists/{id}/reorder` | Move from one position to another, keeping positions contiguous | Owner | #19 |

### Users and follows

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| GET | `/users/{id}` | Public profile: display name, follower and following counts, `followed_by_me`; 404 for a hidden user | Public | #33 |
| GET | `/users/{id}/tracks?sort=` | The user's published public tracks, newest first or most played, keyset paginated | Public | #33 |
| PUT | `/users/{id}/follow` | Follow | User | #20 |
| DELETE | `/users/{id}/follow` | Unfollow | User | #20 |
| GET | `/users/{id}/followers` | Followers | User | #20 |
| GET | `/users/{id}/following` | Following | User | #20 |
| PUT | `/users/{id}/block` | Block (hides content both ways) | User | #26 |
| DELETE | `/users/{id}/block` | Unblock | User | #26 |
| GET | `/me/blocks` | The users you blocked, with avatar if available, newest first in keyset pages | User | #26 |

### Comments

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| GET | `/tracks/{id}/comments` | Comments with one level of replies | User | #21 |
| POST | `/tracks/{id}/comments` | Post a comment or reply (`parent_id`); terms gate, word filter, rate limit | User (terms) | #21 |
| PATCH | `/comments/{id}` | Edit own comment | Owner (author) | #21 |
| DELETE | `/comments/{id}` | Delete own comment, or any comment on own track | Owner (author or track owner) | #21 |

### Reports and moderation

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| POST | `/reports` | Report a track, comment, playlist or user profile the caller can see; reason copyright, abuse, spam or other; a repeat while open answers 200 with the open report | User | #26 |
| GET | `/me/reports` | Your reports, newest first in keyset pages, with open or resolved state and a coarse outcome. The target label follows current visibility. | User | #116 |
| GET | `/admin/moderation` | Queue of open reports and held-for-review tracks with evidence, oldest first; `state=resolved` lists resolved reports | Admin | #26 |
| POST | `/admin/moderation/{id}/actions` | `{id}` is the target's id and the body names `target_type`: remove or restore a track, comment or playlist; clear a profile's bio and avatar; warn; ban or suspend an account; uphold copyright strike (removes the track, the third strike bans uploads); audit-logged | Admin | #26 |
| GET | `/admin/users` | Keyset directory with status and role filters. If `q` contains `@`, it searches only for an exact case-insensitive email on an account that has yet to be deleted. Other search terms use fuzzy display-name matching. One email-read audit event per page. | Admin | #116 |
| GET | `/admin/users/{id}` | Profile, email, role, account state, upheld strikes, track counts, and separately paged reports and moderation history. Email read is audited. | Admin | #116 |
| PUT | `/admin/users/{id}/role` | Promote or demote an account, with an audit event. Self-demotion and removing the last active admin are refused. | Admin | #116 |
| (open) | path set in #5 | List `failed` jobs and retry one | Admin | #5 |
| (open) | path set in #13 | Start `backfill_analysis(version, batch_size)` | Admin | #13 |

`suspend` uses `days` from 1 to 365 and answers 201. `ban` and `suspend` accept an optional `reason_for_user` of up to 500 characters. `restore` clears the restriction. Account-targeted actions work without a report.

### Legal

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| GET | `/legal/{doc}` | Current version of the terms (`terms`), privacy policy (`privacy`) or copyright and takedown policy (`copyright`), as Markdown | Public | #27 |
| POST | `/me/terms` | Accept the current terms version (409 `terms-outdated` for another one) | User | #27 |

### Internal

| Method | Path | Purpose | Auth | Issue |
|---|---|---|---|---|
| POST | `/internal/cron` | Called by a scheduled GitHub Actions workflow; enqueues periodic jobs and wakes the worker | Secret (`CRON_SHARED_SECRET`) | #5 |
| POST | `/wake` (worker) | Start draining the queue; returns 202 | Private | #5 |
| GET | `/healthz` (worker) | Worker liveness | Private | #5 |

The `/wake` endpoint answers 503 once an idle worker has started shutting down; `enqueue_and_wake()` retries on 503 or a connection error, and Fly's autostart brings up a fresh machine (#5).

The first admin comes only from `python -m watify.admin promote <email>`. The CLI promotion is audited. Existing active admins can manage later role assignments through `PUT /admin/users/{id}/role` (D-083, #116).

## Gaps in the catalogue

Not defined by any issue yet (also listed in `results/docs-writer.md`):

- Listing a user's playlists.
- Editing a published track's metadata and deleting a single track.
- Re-issuing an upload URL after the 15-minute PUT URL expired.
