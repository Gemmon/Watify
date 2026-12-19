# Watify MVP plan

- Status: draft for review (2026-11-22)
- Decisions: every choice below cites its row in [docs/decisions-log.md](docs/decisions-log.md) (`D-xxx`); the ADRs in `docs/adr/` hold context, alternatives and sources.
- Research behind it: [results/stack-researcher.md](results/stack-researcher.md), [results/audio-ml-researcher.md](results/audio-ml-researcher.md), [results/ops-researcher.md](results/ops-researcher.md), [results/mobile-researcher.md](results/mobile-researcher.md) (crew workers, receipts checked against `briefs/`).
- Issues: split with `split-plan` into GitHub issues on Gemmon/Watify; the approved table is [docs/plan/issues.md](docs/plan/issues.md).

## Goal and scope

Watify lets people upload music, stream it on the web and on Android, find it by genre, BPM and text, and get recommendations based on their taste and previous listens. It is a non-commercial MVP for a small team, sized for under 1,000 users and 10,000 tracks, running on free tiers with a planned move to one small VPS (D-001, D-005, D-006).

In scope for the MVP (D-009, D-010): accounts (email + password, Google); upload; streaming playback; automatic genre, style, BPM and key analysis; browse by genre and BPM; search; "More like this" and "For you" recommendations; likes; playlists; following users with a new-uploads feed; comments; reporting, blocking and moderation; account deletion and data export.

Not in the MVP: iOS (later, needs Sign in with Apple), offline downloads, HLS/adaptive streaming, monetisation, collaborative-filtering recommender (added at about 50k listen events), Android Auto, messaging.

## Architecture at a glance

```mermaid
flowchart LR
  Web[Web SPA on Cloudflare Pages] -- /api/* same-origin proxy --> API
  Android[Android app] --> API
  API[FastAPI on Fly.io] --> PG[(Neon Postgres + pgvector + queue)]
  API -- presigned PUT/GET URLs --> Web
  API -- presigned PUT/GET URLs --> Android
  Web -- upload / stream --> R2[(Cloudflare R2 watify-media)]
  Android -- upload / stream --> R2
  API -- POST /wake --> W[Worker on Fly.io: ffmpeg, Essentia]
  W --> PG
  W --> R2
```

| Component | Technology | Runs on (free phase) | Runs on (VPS phase) | Decision |
|---|---|---|---|---|
| API | Python 3.14, FastAPI, SQLAlchemy 2, Alembic | Fly.io shared-cpu-1x, auto-stop | docker compose | D-002, D-013 |
| Worker | same Python project, ffmpeg, Essentia | Fly.io machine woken on demand | docker compose, always on | D-005, D-015 |
| Database and queue | PostgreSQL 18 (or 17) + pgvector, pg_trgm, unaccent, citext | Neon Free (Frankfurt) | docker compose | D-014, D-015 |
| Object storage | S3 API: R2 (prod and a dev prefix for local runs), SeaweedFS (CI tests) | R2 | R2 | D-016, D-031 |
| Web | React + TypeScript + Vite, TanStack, Tailwind + shadcn/ui | Cloudflare Pages + Pages Function proxy | same | D-003, D-023, D-024 |
| Android | Kotlin, Compose, Media3, Retrofit | APK downloaded from the website (replaced by D-096; was Google Play internal testing) | same | D-004, D-025, D-068, D-096 |
| CI/CD | GitHub Actions, Fly remote builders, wrangler | GitHub-hosted runners (private repo) | same | D-007, D-027, D-031 |

## 1. Repository, tooling and local stack

Goal: anyone on Windows, macOS or Linux clones the repo and runs the API and web natively, without Docker; GitHub Actions runs everything that needs containers (D-031).

- Monorepo layout (D-012): `backend/` (one uv project, package `watify`, two Dockerfiles: `Dockerfile.api` slim, `Dockerfile.worker` with ffmpeg and models), `web/` (pnpm), `android/` (Gradle wrapper, version catalog), `infra/` (`fly.api.toml`, `fly.worker.toml`, Pages Function, R2 CORS JSON), `docs/`, `.github/workflows/`.
- Local development without Docker (D-031, replaces D-030): a personal Neon branch per developer in `.env.local`, the API with `uv run uvicorn --reload`, the web with `corepack pnpm dev` and its `/api` proxy, a console mail sender, and a dev prefix in the R2 bucket; written up in `docs/operations/local-dev.md` (#2).
- `.env.example` documents every variable; config is read only from the environment (D-006 portability rules).
- pre-commit hooks: ruff, prettier/eslint, ktlint, gitleaks, end-of-file fixes.
- Developer machines need no Docker and, while Android is deferred, no JDK (D-031).
- A first spike checks the assumptions that were "unconfirmed" in research before code depends on them: essentia-tensorflow install and per-track CPU/RAM on x86_64, Neon's Postgres major and extensions, Fly autostart through Flycast, R2 presigned PUT + CORS + Range, Procrastinate on Neon, cookie handling in the Pages Function proxy, branch protection on a private Free repo, Actions minutes per run.

## 2. Backend API foundation

Goal: a FastAPI service with configuration, logging, errors, health checks, OpenAPI export and a job queue that every feature builds on.

- App factory with routers per domain (`auth`, `users`, `tracks`, `uploads`, `search`, `browse`, `recs`, `social`, `moderation`, `admin`, `internal`).
- pydantic-settings for env config; structlog JSON logs with a request id; errors as RFC 9457 `application/problem+json`; Sentry SDK (D-028).
- `/healthz` (process up) and `/readyz` (database reachable); `X-Release` header with the commit SHA.
- `python -m watify.export_openapi` writes `backend/openapi.json`; CI fails when it is stale (D-024, D-025 generate clients from it).
- Pagination: keyset (cursor) everywhere a list can grow.
- Rate limiting on auth and posting endpoints (in-process limiter is enough with one API machine; revisit on the VPS).
- Job queue in Postgres (D-015): Procrastinate if the spike confirms it, else an own `jobs` table with `SELECT ... FOR UPDATE SKIP LOCKED`. Tasks are idempotent, retried with exponential backoff, and end in `failed` for admin retry. `enqueue_and_wake()` inserts the job and fires `POST WORKER_WAKE_URL`; the worker drains the queue and exits after `WORKER_EXIT_WHEN_IDLE_SECONDS`. To close the shutdown race, an idle worker first stops accepting wakes (`/wake` answers 503), checks the queue once more and exits only if it is empty; `enqueue_and_wake()` retries the wake a few times with backoff on 503 or a connection error, and Fly's autostart then starts a fresh machine. Periodic jobs are enqueued by a scheduled GitHub Actions call to `POST /internal/cron` (shared secret).

## 3. Database and data model

Goal: one PostgreSQL schema, managed by Alembic, that serves accounts, tracks, analysis, search, social features, moderation and recommendations (D-014).

Main tables (v1):

| Area | Tables |
|---|---|
| Accounts | `users` (citext email, display name, role, status), `auth_identities` (provider, subject), `refresh_tokens` (hash, family, expiry, revoked), `email_tokens`, `terms_acceptances` (user, terms version) |
| Tracks | `tracks` (owner, title, description, tags, status, visibility, duration, published_at, search_document), `track_files` (kind: original, stream, cover, peaks; storage key, size, sha256; Chromaprint fingerprint on the original's row, D-019) |
| Analysis | `track_analysis` (track, analyzer, model_id, model_version, bpm, bpm_confidence, octave_flag, key, scale, loudness_lufs, genres JSONB top-3, top_genre, top_style), `track_embeddings_<model>` (track, `halfvec(n)`, HNSW index), `track_overrides` (uploader corrections of genre and BPM) |
| Social | `likes`, `playlists` (visibility, removed_at, removed_by), `playlist_tracks` (position), `follows`, `comments` (parent for one level of replies), `blocks` |
| Behaviour | `listen_events` (user, track, event `start` or `end`, position_ms, listened_ms, source, client_event_id; 180-day retention), `listen_daily` (daily per-user-per-track roll-up), `track_stats` (play counts), `user_taste` (vector per model), `rec_impressions`, `onboarding_genres` |
| Moderation | `reports` (track, comment, playlist or user profile), `moderation_actions`, `strikes`, `banned_identities` (hashed email kept after deletion for the repeat-infringer rule), `audit_log` |
| Queue | Procrastinate tables or `jobs` |

- Search columns: `tracks.search_document` tsvector (`simple` + unaccent) over title, uploader display name, tags and effective genre/style, maintained by one database function the write paths call plus a reindex job (not a GENERATED column: it cannot read other tables); trigram index on titles and display names (D-020).
- Migrations are expand/contract so the previous release keeps working during a deploy (AGENTS.md rule).
- Seed data and audio fixtures: generated click tracks at known BPMs (90, 120, 128, 174), sine and noise clips, and a few CC0 music tracks per top-level genre, each recorded in `LICENSES.md` (D-026).

## 4. Storage, upload and audio delivery

Goal: files go straight between clients and object storage; the API only signs URLs and records state.

- Storage adapter over the S3 API (boto3); one private bucket `watify-media`; key layout `tracks/{track_id}/original`, `tracks/{track_id}/stream.m4a`, `tracks/{track_id}/peaks.json`, `tracks/{track_id}/cover-{size}.webp`, `backups/` (D-016).
- Upload flow (D-017): `POST /tracks` creates a draft and returns a presigned PUT (content type pinned, 15 min). Client uploads, then calls `POST /tracks/{id}/complete`. API checks size with HEAD (≤ 200 MB), sets `uploaded`, enqueues `process_track`. States: `draft → uploaded → processing → ready → published` with `rejected`, `failed`, `held_for_review`, `removed`. Per-user daily upload quota.
- Worker `process_track` (D-018): ffprobe validation (audio stream, ≤ 20 min), loudness to -14 LUFS (D-081, D-072), AAC-LC 160 kbps 48 kHz `.m4a` with faststart, peaks JSON (1,000 bins, numpy), cover resized to WebP 512 and 256 (Pillow), then analysis (§ 5). Originals deleted 7 days after success.
- `GET /tracks/{id}/stream` returns JSON `{url, expires_at}` with a presigned GET valid for 1 hour (no redirect: an `<audio>` element cannot send the Bearer header, and the Pages proxy never follows redirects, so audio bytes never pass through it); clients set the audio source to that URL and seek with Range requests. Access goes through the shared visibility helper: the track is published, its visibility allows the caller and no block exists either way; owners always. Covers and peaks URLs are returned presigned in track JSON.
- Multipart upload (D-076): send `size_bytes` when creating a draft, then call `POST /tracks/{id}/upload-parts` to sign missing 8 MiB slices. The API or worker assembles the file once all slices arrive. Drafts can be resumed for 24 hours.
- R2 bucket CORS rule allows PUT and GET from the Pages origin; lifecycle rule aborts stale uploads and expires `backups/` after 14 days.
- Faster uploads that do not need the page (D-081, D-082): a track is playable about 15 s after its last byte; the file is sent while the user fills in the form; after the last byte the server finishes and, with "publish when ready", publishes; a cut-off transfer resumes when Watify is opened again. Issues: [docs/plan/uploads-split.md](docs/plan/uploads-split.md).

## 5. Audio analysis pipeline

Goal: every published track gets BPM, key, loudness, genre and style, and an embedding for similarity, automatically (D-005). There is no duplicate check (D-062, superseding D-019).

- `Analyzer` interface: `name`, `model_id`, `model_version`, `analyze(path) -> AnalysisResult`; results stored per (track, analyzer, model_version); `ACTIVE_ANALYZER_VERSION` selects what reads use.
- `EssentiaAnalyzer` (non-commercial): decode once to 16 kHz mono; BPM from RhythmExtractor2013 and TempoCNN with confidence and a half/double-time flag; key and scale; loudness; Discogs-EffNet embedding (mean over patches) and Genre Discogs400 head → top-3 styles, mapped to the 15 top-level Discogs genres for grouping. Long tracks are analysed on bounded windows to cap CPU.
- Models are fetched at image build time with pinned checksums; the worker image is x86_64 (no Linux arm64 wheel).
- Duplicates: not checked (D-062, decided 2026-12-11, supersedes D-019); copies may be uploaded, and copyright complaints go through reports and takedowns (D-029).
- Re-analysis: a backfill task runs a new analyzer version over all tracks in batches beside the old rows, then a config switch moves reads.
- Uploaders can correct genre and BPM (×2/÷2 buttons); corrections are kept as labelled data for a future own classifier.
- Before monetisation: swap to permissive models (librosa or Beat This! for tempo, LAION-CLAP for embeddings and zero-shot genre) or license the Essentia models (licensing review issue).

## 6. Accounts and authentication

Goal: secure, portable accounts with email + password and Google (D-010, D-022).

- Register with terms acceptance → verification email (signed token, 24 h, sent over SMTP; the console mailer logs it locally and in tests) → login.
- argon2id hashes; access JWT 15 min (HS256 with key id); refresh token 30 days, hashed, rotated on use, reuse revokes the family; logout revokes.
- Web: access token in memory; refresh token in an HttpOnly, Secure, SameSite=Strict cookie on `/api/auth`, possible because the web reaches the API same-origin through the Pages Function proxy (D-023).
- Android: requests carry `X-Client: android`; the API then reads the refresh token only from the JSON body and ignores any cookie, and a request that carries the refresh cookie never gets a refresh token in a response body, so page JavaScript can never obtain one (D-022).
- Google: web uses the authorization-code flow with PKCE, state and nonce, handled by the API (Authlib); state, nonce and PKCE verifier live in a short-lived HttpOnly, Secure, `SameSite=Lax` cookie on `Path=/api/auth/google` (Lax, because Google's callback is a cross-site top-level navigation that would drop a Strict cookie); Android uses Credential Manager and posts the Google ID token to `/auth/google/token`, verified with google-auth against both client ids. A Google identity links to an existing account only when that account's email is already verified; if the existing account is unverified, Google sign-in takes it over: the password is cleared, every refresh-token family is revoked and the email is marked verified (blocks pre-account takeover). (D-100: tokens are checked with PyJWT against Google's JWKS over `httpx2`, not with Authlib or google-auth; the consent screen stays in Testing until the closed beta; every developer debug keystore has its own Android client; a new Google account accepts the terms right after its first sign-in.) (D-101: an email decides the account only when Google runs its mailbox, a Gmail address or a Workspace `hd` equal to its domain; otherwise a Google identity not yet linked is refused with 403 `google-email-not-authoritative`, with no link, takeover or new account.)
- Rate limits on register, login, refresh and reset, keyed by client IP and email; generic error messages (no account enumeration). The Pages Function sends the client IP from `CF-Connecting-IP` as `X-Client-IP` with `X-Proxy-Secret` (`PROXY_SHARED_SECRET`); the API trusts `X-Client-IP` only when the secret matches (constant-time compare), otherwise it uses the socket peer.
- Account management: profile (display name, avatar, bio), change email and password, data export (JSON), account deletion (in-app and a public web page; deletes content and storage objects, revokes tokens, anonymises listen events; a user with an upheld copyright strike or a ban leaves a `banned_identities` row, the SHA-256 of the normalised email with the reason and strike count, and registration and Google sign-in refuse a matching email) (D-029).
- Owner task: Google Cloud OAuth consent screen and client ids (web, Android with debug and upload-key SHA-1) (done in #17; the release key's SHA-1 replaced the upload key, D-096; one debug client per developer, D-100; the consent screen is In production since 2026-12-19, D-104).

## 7. Social features

Goal: likes, playlists, follows with a feed, and comments, all respecting blocks (D-009).

- Likes: like, unlike, list; a like is the strongest positive signal for recommendations.
- Listen events: a play sends `start` and `end`; `end` carries `listened_ms` and is sent on completion, skip, stop or app close; both carry position, source context and a client event id for idempotency; no periodic progress events. A `start` with no `end` after 24 hours is closed by the nightly job. A play counts at ≥ 30 s listened; `track_stats` updated by a job. Retention: raw events older than 180 days roll up into a daily per-user-per-track aggregate (`listen_daily`) and are deleted, which keeps Neon storage bounded (D-006).
- Playlists: public or private; add, remove, reorder with contiguous positions; cover from the first tracks.
- Follows: follow, unfollow, lists; feed of followed users' newly published tracks (keyset pagination).
- Comments: flat with one level of replies; edit and delete own; track owners can delete comments on their tracks; word filter; rate limit; terms accepted before the first comment.
- Blocks hide content in both directions in feed, search, comments, playlists and recommendations.

## 8. Search and genre/BPM browse

Goal: find music by text, genre, style, BPM range and key, fast enough on 10,000 tracks (D-020).

- `GET /search?q=&genre=&style=&bpm_min=&bpm_max=&key=&sort=`: tsvector ranking unioned with trigram similarity for typos; filters in SQL; keyset pagination; only published, visible, non-blocked content.
- `GET /genres`: 15 top-level genres with their styles and track counts; `GET /tracks?genre=&bpm_min=&bpm_max=&sort=new|popular`.
- BPM buckets for browsing: under 80, 80–99, 100–119, 120–139, 140–159, 160+; half/double-time tracks shown with both values when the octave flag is set.
- Effective genre and BPM = uploader override if present, else active analysis.
- Budget: p95 under 200 ms for search on 10,000 seeded tracks (local benchmark); Meilisearch only if this fails.

## 9. Recommendations

Goal: "More like this", "For you" and "Because you listened to X", based on audio similarity and the listener's history (D-021).

- More like this: HNSW nearest neighbours on the active embedding, filtered (published, not blocked, not own), MMR re-ranking for diversity, at most 2 tracks per uploader in the top 10; p95 under 100 ms at 10,000 tracks.
- Taste vector per user: recency-weighted mean of embeddings of liked (3), completed (1) and skipped (-0.5) tracks, refreshed by a job after new events and nightly.
- For you: candidates from the taste vector's neighbours, new uploads of followed users, and popular tracks in onboarding genres; recently played tracks excluded; blended and diversified; a new user picks 3+ genres at onboarding (cold start).
- Because you listened to X: neighbours of recently completed tracks.
- Logging: impressions and clicks per shelf; offline evaluation script (hit-rate@10 on held-out listens vs a popularity baseline) runs in CI on seed data.
- Later: implicit ALS (`implicit`, MIT) as a hybrid signal once there are about 50k listen events.

## 10. Moderation, safety and legal

Goal: meet Google Play's UGC and account-deletion rules and handle infringing uploads responsibly (D-019, D-029).

- Terms of use (uploader warrants rights; versioned; accepted before the first upload or comment), privacy policy, copyright and takedown policy with a contact address, all served by the app.
- Report a track, comment, playlist or user profile; block a user; admin role with a moderation queue (held-for-review uploads, reports) and actions (remove and restore tracks, comments and playlists; clear a profile's bio and avatar; warn; ban); repeat-infringer rule: 3 upheld copyright strikes ban uploads, and it survives account deletion through `banned_identities`; every action in the audit log.
- The first admin is made with a CLI command, `python -m watify.admin promote <email>`, run against the database and logged; no endpoint grants the admin role.
- Legal texts are drafted by a worker and approved by the owner (waiting issue). Not legal advice.
- Licensing review before opening beyond the team or earning money: AGPL (Essentia, worker source), CC BY-NC-SA model weights, Discogs taxonomy terms (D-005, D-007).
  - Done (D-103, #29): non-commercial; the whole repository under AGPL-3.0-or-later; models stay CC BY-NC-SA; `LICENSE`, `docs/third-party-licenses.md`, a Licenses page and a Source code link on the web and in the Android settings. Monetising needs a new decision first.

## 11. Web frontend

Goal: a React SPA with a player that never stops on navigation, and screens for every MVP feature (D-003, D-024).

- Vite + React + TypeScript strict, pnpm, TanStack Router and Query, client generated by openapi-ts from `backend/openapi.json`, Tailwind + shadcn/ui, Sentry.
- `web/functions/api/[[path]].ts` proxies `/api/*` to the Fly API with `redirect: "manual"` (D-023, D-031); local dev uses Vite's proxy.
- Player: one `HTMLAudioElement` in the root layout whose source is the presigned URL from `GET /tracks/{id}/stream`, Zustand queue store (play, pause, seek, next, previous, shuffle, repeat), Media Session API metadata and actions, canvas waveform from peaks, keyboard shortcuts, listen events (`start`, `end`) with the `end` sent by `sendBeacon` on page hide.
- Screens: auth (register, verify, login, Google, reset), home (For you, feed, popular by genre), search with filters (BPM range slider), genre and BPM browse, track page (waveform, More like this, comments), profile (uploads, playlists, follow), library (likes, playlists), upload (picker, progress, processing status, analysis results with corrections), settings (profile, password, delete account, export), report and block dialogs, admin moderation queue, legal pages, public account-deletion page.
- Accessibility: keyboard-operable player and dialogs, labelled controls, prefers-reduced-motion.

## 12. Mobile app (Android)

Goal: a native Android app with background playback, uploads from the device and the same features as the web (D-004, D-025).

- Kotlin 2, Compose Material 3, Navigation Compose, manual DI (D-068), Retrofit + OkHttp + kotlinx.serialization with an openapi-generator client; build variants `dev` (the locally running API via `10.0.2.2`) and `prod` (`https://<pages-domain>/api`, the same proxy as the web, so a VPS move needs no app release; D-023).
- Auth: email + password and Credential Manager Google sign-in; tokens in encrypted DataStore; OkHttp authenticator refreshes the access token.
- Playback: Media3 ExoPlayer in a `MediaSessionService` (foreground service type `mediaPlayback`, permission `FOREGROUND_SERVICE_MEDIA_PLAYBACK`), notification and lock-screen controls, queue, audio focus and becoming-noisy handling, SimpleCache for streamed audio; `MediaLibraryService` later for Android Auto.
- Upload: Storage Access Framework picker (`audio/*`), metadata form, WorkManager foreground job (foreground service type `dataSync`, permission `FOREGROUND_SERVICE_DATA_SYNC`) streaming the file to the presigned PUT with a progress notification, retry with backoff.
- Listen events (`start`, `end`) sent as ordinary, non-foreground WorkManager work with a network constraint; POST_NOTIFICATIONS asked in context.
- Screens mirror the web: home, search with filters, browse, track detail, library, profile, upload, settings (in-app account deletion), report and block.
- Store tasks (owner): Play Console developer account, app, Data safety form, UGC and foreground-service declarations, privacy-policy and account-deletion URLs, internal-testing testers (replaced by D-096: no store; the owner's release key instead, see the [Android website distribution plan](docs/plan/next/android-website-distribution.md)).

## 13. Tests

Goal: unit tests run natively on any machine; CI runs every suite against real services in service containers (D-026, D-031).

- Backend: pytest unit tests; integration tests against `TEST_DATABASE_URL` (a Postgres + pgvector service container in CI, a Neon dev branch locally) and SeaweedFS as a CI service container; emails through the console mailer; coverage ≥ 80% on domain modules; analysis tests on generated fixtures.
- CI also builds the real API and worker images and checks the API image answers `/healthz`.
- Contract: Schemathesis against the API container from `openapi.json` (no 5xx), oasdiff breaking-change check on PRs.
- Web: Vitest + Testing Library + MSW; Playwright journeys against the API and web started in the CI job (main and nightly, traces on failure).
- Android: JUnit, MockK, Turbine, Robolectric on every PR; Maestro flows on an emulator on demand and before releases.
- Load: k6 scenarios (browse, search, stream redirect, upload) before the VPS move and before launch.

## 14. CI/CD

Goal: every pull request is tested within the private repo's minute budget, and every merge to main deploys to the free tier (D-007, D-027).

- PR workflow: path filters per component plus one always-running `ci-gate` job; backend lint, types, tests; web lint, types, tests, build; Android lint, unit tests, assemble; Docker builds with buildx and GHA cache; `openapi.json` drift check; contract tests.
- Security: Dependabot (uv, npm, gradle, docker, actions), Semgrep Free, Trivy on images (fail on fixable HIGH/CRITICAL), gitleaks.
- Main workflow (`deploy.yml`, after a green CI on main): Fly builds and deploys the API and worker on its remote builders, labelled with the SHA; Alembic migrations as Fly's release command; `wrangler pages deploy` the web build; smoke-test `/api/healthz` for the SHA; rollback by running the workflow with the previous SHA. Secrets are repository secrets, because GitHub Free has no environment secrets for a private repository (D-031).
- Android release: on tag `android-v*`, build a signed AAB and upload to Play internal testing (replaced by D-096: build a signed APK and put it and a version manifest in R2).
- Budget: estimated about 1,200 of 2,000 Actions minutes a month; measured per run and recorded; emulator E2E only on demand.
- Branch protection on a private Free repository is unavailable (spike #3, D-032): merge only on a green ci-gate, deploys only after green CI; GitHub Pro for the owner is the revisit step.

## 15. Hosting and operations

Goal: run at $0 with visible limits, real backups and a rehearsed path to a VPS (D-006, D-028).

- Owner creates accounts: Cloudflare (R2 bucket, Pages project, scoped token), Neon (Frankfurt), Fly.io (card, `watify-api`, `watify-worker`, deploy token), Sentry, a transactional email provider (free tier, SMTP); secrets go into GitHub repository secrets (environment secrets need GitHub Pro on a private repository, D-031).
- Fly: API `auto_stop_machines` with `min_machines_running = 0`; worker reachable only through Flycast with `auto_stop_machines = "off"` and `auto_start_machines = true`, so the proxy never stops it mid-job: it autostarts on `/wake` and stops only because the process exits when idle; region `fra` next to Neon `aws-eu-central-1`.
- Observability: Sentry in all four components with release = SHA; JSON logs; a weekly budget workflow reports Neon storage and compute-hours, R2 storage and Fly usage against the move thresholds (Neon > ~800 MB, compute-hours low, Fly bill > $5, analysis waits growing).
- Backups: nightly pg_dump → age-encrypted → R2 `backups/` (14 days); monthly restore drill into a fresh Neon branch.
- VPS migration runbook, dry-run before it is needed: Hetzner x86 VPS, cloud-init (Docker, ufw, unattended upgrades), `infra/compose.prod.yaml` with Caddy (TLS), pg_dump/pg_restore from Neon, switch the Pages proxy's `API_ORIGIN` (web and Android both follow), rollback by switching back; images move to GHCR with retention or the repo goes public; the VPS origin needs a hostname for TLS (buy a domain, about $10/year, or use an IP-based name such as sslip.io): decided in the runbook issue.
- Closed beta launch: owner checklist (legal texts approved, licensing review done, deploy green, backups verified, moderation queue staffed, Play internal testing live (replaced by D-096: the app installs from `/download` and the update prompt works)).

## Milestones

Rough sequencing for a small team; issues carry the exact order through `Depends on` and `Blocked by`.

| Milestone | Content | Plan sections |
|---|---|---|
| M0 Foundations | skeleton, local development without Docker, API skeleton, schema, queue, external accounts, spike | § 1, § 2, § 3, § 15 (accounts) |
| M1 Upload → analyse → play | storage, upload, transcode, analyzer, email auth, web skeleton, player, upload UI | § 4, § 5, § 6, § 11 |
| M2 Discover | search, browse, likes, playlists, follows, comments, recommendations, web discovery screens | § 7, § 8, § 9, § 11 |
| M3 Android | skeleton, playback service, upload, screens, Play internal testing (replaced by D-096: APK from `/download`) | § 12 |
| M4 Hardening and closed beta | moderation, legal, CI/CD, security, E2E, load test, backups, observability, VPS runbook, launch | § 10, § 13, § 14, § 15 |

## Risks and open questions

- Licensing: Essentia AGPL and CC BY-NC-SA weights bind Watify to non-commercial use; the licensing review issue must close before any opening or monetisation (D-005, D-007).
- Free-tier fragility: Fly's $5 allowance, Neon's 1 GB and 100 compute-hours, R2's 10 GB; the budget check and the VPS runbook are the mitigation (D-006).
- Several research facts are marked "unconfirmed" (Fly autostart via Flycast, Procrastinate on Neon, essentia CPU time, branch protection on private Free): the spike resolves them before dependent work.
- Copyright: covers and remixes escape automated checks; the takedown process and repeat-infringer rule carry them (D-019, D-029). Not legal advice.
- Docker is not installed on the planning machine; every developer needs Docker Desktop or an equivalent.
- Google Play rules for new personal developer accounts (closed-testing requirements before production) were not researched; internal testing is the MVP channel (replaced by D-096: Play is dropped for now, so this risk does not apply; Google's developer verification replaces it, see the Android website distribution plan).
- Media backups: `pg_dump` covers the database only. Once originals are deleted (D-016), the stream files in R2 are the only copy of the audio, and the backups sit in the same R2 account. The backups issue decides whether to mirror `tracks/` to a second provider (for example Backblaze B2's free 10 GB).
- Recommendation quality with very few users rests on audio embeddings; the evaluation script and impression logging show whether it works.

## Sources

The research files linked at the top, each with its own source list, and the ADRs in `docs/adr/`.
