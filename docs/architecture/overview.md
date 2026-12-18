# Architecture overview

How Watify is put together: who talks to what, what each part does, how the main flows run, where it is deployed in the free phase and after the VPS move, and the rules that cut across every component. Every choice cites its decision in [the decisions log](../decisions-log.md); details per area are in [data-model.md](data-model.md), [audio-pipeline.md](audio-pipeline.md), [the API overview](../api/overview.md), [deployment](../operations/deployment.md) and [the Android guide](../mobile/android.md).

- Status: initial design, 2026-11-22. No application code exists yet; [plan.md](../../plan.md) and [the issues](../plan/issues.md) create it.
- Scale it is built for: under 1,000 users and 10,000 tracks, a small team, $0 hosting first (D-001, D-006).

## System context

```mermaid
flowchart LR
  L["Listener"] --> W["Watify"]
  U["Uploader"] --> W
  M["Moderator / admin"] --> W
  W -- "OIDC sign-in" --> G["Google identity"]
  W -- "SMTP: verification and reset mail" --> E["Transactional email provider"]
  W -- "errors with release SHA" --> S["Sentry"]
  GH["GitHub Actions"] -- "deploy, cron, backups, budget check" --> W
  W -- "Android builds on tags" --> P["APK in R2, offered on /download"]
```

| External system | Used for | Decision |
|---|---|---|
| Google identity (OAuth client ids for web and Android) | Sign in with Google | D-010, D-022, D-025 |
| Transactional email provider over SMTP (provider not chosen yet) | Verification, password reset, email change | D-010 |
| Sentry (Developer free plan) | Errors from all four components | D-028 |
| GitHub Actions | CI, deploy, scheduled cron call, nightly backup, weekly budget check | D-007, D-015, D-027, D-028 |
| APK in R2, offered on `/download` | Android distribution: a signed APK and a version manifest under `app/android/` in R2, downloaded from the website (Google Play is dropped for now) | D-096 |

## Containers

```mermaid
flowchart LR
  subgraph Clients
    SPA["Web SPA: React + Vite"]
    AND["Android app: Kotlin, Compose, Media3"]
  end
  subgraph Cloudflare
    PAGES["Cloudflare Pages: static SPA"]
    PF["Pages Function: /api/* proxy"]
    R2[("R2 bucket watify-media")]
  end
  subgraph Fly["Fly.io, region fra"]
    API["API: FastAPI, watify-api"]
    WK["Worker: ffmpeg, Essentia, watify-worker"]
  end
  PG[("Neon Postgres: data, pgvector, FTS, job queue")]
  SPA -- "same-origin JSON" --> PF
  PF -- "API_ORIGIN" --> API
  AND -- "HTTPS JSON, /api/*" --> PF
  SPA -- "presigned PUT and GET" --> R2
  AND -- "presigned PUT and GET" --> R2
  API --> PG
  API -- "HEAD, DELETE, presign" --> R2
  API -- "POST /wake over Flycast" --> WK
  WK --> PG
  WK -- "originals in, stream, peaks, covers out" --> R2
```

| Container | Technology | Responsibility | Decision |
|---|---|---|---|
| Web SPA | React + TypeScript strict, Vite, TanStack Router and Query, Tailwind + shadcn/ui, Zustand, openapi-ts client | All web screens; one persistent `HTMLAudioElement` player; listen events (`start`, `end`) | D-003, D-024 |
| Pages Function proxy | `web/functions/api/[[path]].ts` | Forwards `/api/*` (method, path, query, body, cookies, `Set-Cookie`) to `API_ORIGIN` so the refresh cookie is first-party; never follows redirects (`redirect: "manual"`); sends the client IP as `X-Client-IP` with `X-Proxy-Secret` | D-023, D-031 |
| Android app | Kotlin 2, Compose Material 3, Retrofit + OkHttp, Media3, WorkManager | All screens, background playback service, background uploads; talks to the API through the same Pages Function proxy as the web (`https://<pages-domain>/api`) | D-004, D-025 |
| API | Python 3.14, FastAPI, SQLAlchemy 2 async, psycopg 3, Alembic, pydantic v2 | Auth, all REST endpoints, URL signing, state machine, enqueue and wake | D-002, D-013 |
| Worker | Same Python project, `Dockerfile.worker` with ffmpeg and models, x86_64 | Drains the Postgres queue: processing, analysis, recommendations refresh, stats, deletion, cleanup, backfill | D-005, D-013, D-015 |
| Postgres | PostgreSQL 18 (or 17) with vector, pg_trgm, unaccent, citext | Relational data, full-text and trigram search, embeddings with HNSW, job queue | D-014, D-015, D-020 |
| Object storage | Cloudflare R2 (prod), SeaweedFS (local and tests), via the S3 API | Originals (7 days), stream files, peaks, covers, avatars, encrypted backups | D-016 |

## Components inside the API and worker

| Component | Lives in | Responsibility | Source |
|---|---|---|---|
| App factory and routers | `watify.api.create_app()`; routers `auth`, `users`, `tracks`, `uploads`, `search`, `browse`, `recs`, `social`, `moderation`, `admin`, `internal` | One router per domain; settings from env only | plan.md § 2, #4 |
| Error handling | API | RFC 9457 problem+json for every error | plan.md § 2, #4 |
| Pagination helper | API | Keyset cursors and a shared `Page[T]` response model | plan.md § 2, #4 |
| Storage adapter | `watify.storage` | `presign_put`, `presign_get`, `head`, `delete`, `delete_prefix` over boto3; never logs presigned URLs | D-016, #8 |
| Track state machine | API, one module | Owns every transition between draft, uploaded, processing, ready, published, rejected, failed, held_for_review, removed | plan.md § 4, #9 |
| Queue and `enqueue_and_wake()` | API and worker | Insert the job in the caller's transaction, then fire `POST {WORKER_WAKE_URL}/wake` with a short timeout; on 503 or a connection error retry a few times with backoff (Fly autostart then starts a fresh machine); after the retries the job still runs at the next wake or cron | D-015, #5 |
| Worker process | `python -m watify.worker` | `POST /wake` (202) and `GET /healthz`; drains jobs; when idle for `WORKER_EXIT_WHEN_IDLE_SECONDS` (if set) it stops accepting wakes (`/wake` answers 503), checks the queue once more and exits only if it is empty | D-015, #5 |
| Task registry | Worker | `finish_upload` (D-074), `process_track`, `analyze_track` (D-051), `delete_account`, `refresh_taste`, track stats, cleanup of drafts and originals, `backfill_analysis`; idempotent, exponential backoff with jitter, `failed` after max attempts | D-015, #5, #9, #13, #16, #18, #25 |
| Analyzer registry | Worker, analyzer module | `Analyzer` protocol plus `EssentiaAnalyzer`; `ACTIVE_ANALYZER_VERSION` picks what reads use | D-005, #11, #13 |
| Visibility helper | API | One function used by every read path so blocks, removals, privacy and publication apply everywhere | #26 |
| Recommendation service | API (reads) and worker (taste refresh) | kNN on the active embedding, MMR, candidate blending, impression logging | D-021, #24, #25 |
| Mailer | API | SMTP with plain-text and HTML templates; a console sender locally and in tests | D-010, #14 |

## Main flows

### Upload and processing

```mermaid
sequenceDiagram
  autonumber
  participant C as Client (web or Android)
  participant API as API
  participant DB as Postgres
  participant R2 as R2
  participant WK as Worker
  C->>API: POST /tracks (metadata, terms accepted)
  API->>DB: insert track (draft)
  API-->>C: track id + presigned PUT (15 min, content type pinned)
  C->>R2: PUT original
  Note over C,WK: A client that is gone makes no further call: the worker, woken with the draft, looks for the file and does the same (D-074)
  C->>API: POST /tracks/{id}/complete
  API->>R2: HEAD original (size at most 200 MB)
  API->>DB: status uploaded, insert process_track job
  API->>WK: POST /wake (after commit, failures ignored)
  WK->>DB: lock job (SKIP LOCKED or Procrastinate)
  WK->>R2: GET original
  WK->>WK: ffprobe, loudness to -14 LUFS, AAC 160 kbps, peaks, covers
  WK->>R2: PUT stream.m4a, peaks.json, cover-512.webp, cover-256.webp
  WK->>DB: status ready (published with publish_when_ready) or rejected, insert analyze_track job
  C->>API: GET /tracks/{id} (polling with backoff)
  API-->>C: status ready or published, analysis_status pending
  C->>API: POST /tracks/{id}/publish (any time from here, not needed with publish_when_ready)
  WK->>R2: GET original
  WK->>WK: analysis (BPM, key, genre, styles, embedding)
  WK->>DB: track_analysis, embedding, search document
  C->>API: GET /tracks/{id} (polling with backoff until analysis_status is done or failed)
  API-->>C: analysis_status done + analysis
```

Decisions: D-015 (queue and wake), D-016 (storage), D-017 (presigned PUT and validation after upload), D-018 (transcode and peaks), D-062 (no duplicate check, supersedes D-019), D-005 (analysis), D-051 (analysis as its own job after ready). Details: [audio-pipeline.md](audio-pipeline.md).

### Playback

```mermaid
sequenceDiagram
  autonumber
  participant P as Player (web audio element or ExoPlayer)
  participant API as API
  participant R2 as R2
  P->>API: GET /tracks/{id}/stream (Bearer token)
  API->>API: visibility helper (published, visibility allows caller, no block either way, not removed; owners always)
  API-->>P: 200 JSON {url, expires_at} = presigned GET (1 hour)
  Note over P: the player sets its audio source to url
  P->>R2: GET stream.m4a with Range
  R2-->>P: 206 Partial Content
  P->>R2: further Range requests on seek
  P->>API: POST /listens (start, then end with listened_ms on completion, skip, stop or close)
  Note over P,API: when the URL expires mid-session the player asks the API again
```

Decisions: D-018 (progressive AAC, presigned GET returned as JSON, Range), D-021 (listen events), D-024 and D-025 (players). The URL is returned as JSON rather than a 302 because an `<audio>` element cannot send the Bearer header, and a redirect followed by the proxy would stream audio through it (D-023).

### Sign-in with refresh (web)

```mermaid
sequenceDiagram
  autonumber
  participant B as Browser SPA
  participant PF as Pages Function /api/*
  participant API as API
  participant DB as Postgres
  B->>PF: POST /api/auth/login (email, password)
  PF->>API: POST /auth/login
  API->>DB: verify argon2id hash, insert refresh token hash (new family)
  API-->>PF: access JWT (15 min) + Set-Cookie refresh (HttpOnly, Secure, SameSite=Strict, Path=/api/auth)
  PF-->>B: same response, cookie is first-party
  B->>PF: API calls with Authorization Bearer access JWT
  Note over B: access token lives in memory only
  B->>PF: POST /api/auth/refresh (cookie) on load or after 401
  PF->>API: POST /auth/refresh
  API->>DB: token valid and unused? mark used, insert successor in same family
  API-->>B: new access JWT + rotated cookie
  Note over API,DB: a replayed (already used) token revokes the whole family and returns 401
```

Android follows the same rotation but sends `X-Client: android` and keeps the refresh token in the JSON body, stored in encrypted DataStore; an OkHttp authenticator refreshes on 401 (D-022, D-025, #14, #35). In that mode the API reads the refresh token only from the body and ignores cookies, and a request carrying the refresh cookie never gets a token in the body, so web JavaScript cannot extract one. Google sign-in adds the authorization-code flow with PKCE on the web (state cookie `SameSite=Lax`) and Credential Manager ID tokens on Android; a Google identity links only to an account whose email is already verified, and takes over an unverified one ([API overview](../api/overview.md)).

### Recommendation refresh

```mermaid
sequenceDiagram
  autonumber
  participant GH as GitHub Actions schedule
  participant C as Client
  participant API as API
  participant DB as Postgres
  participant WK as Worker
  C->>API: POST /listens (batch with a complete or skip) or like
  API->>DB: insert events, enqueue recs.refresh_taste(user), one waiting per user
  API->>WK: POST /wake, only when the stored taste is missing or older than 15 min
  GH->>API: POST /internal/cron (shared-secret header), every six hours
  API->>DB: enqueue recs.nightly (every user's taste, impressions over 180 days), stats, cleanup
  API->>WK: POST /wake
  WK->>DB: read likes, completions, skips with their embeddings
  WK->>DB: upsert user_taste (weights 3, 1, -0.5, halved every 30 days)
  C->>API: GET /me/recommendations?shelf=for_you
  API->>DB: kNN on taste vector + followed uploads + popular in onboarding genres
  API->>API: exclude own, hidden, blocked, recently played and liked, blend, MMR, 2 per uploader
  API->>DB: insert rec_impressions
  API-->>C: shelf items
  C->>API: POST /listens (start, source recs:for_you): the click
```

Decisions: D-021 (content-first recommender), D-015 (cron through the API, worker wake URL stays private), D-058 (For you, taste refresh, impressions and offline evaluation).

## Deployment views

### Free tier (now)

```mermaid
flowchart TB
  subgraph CF["Cloudflare"]
    PG1["Pages project watify: SPA build"]
    FN["Pages Function /api/*"]
    B1[("R2 watify-media: tracks/, avatars, backups/")]
  end
  subgraph FLY["Fly.io Free plan, fra"]
    A1["watify-api: shared-cpu-1x, auto_stop, min_machines_running = 0, release_command alembic upgrade head"]
    W1["watify-worker: Flycast only, auto_stop off, autostart on /wake, exits when idle, size from spike"]
  end
  N1[("Neon Free, aws-eu-central-1: database watify")]
  GHA["GitHub Actions: CI, deploy, cron, backup, budget"]
  FN --> A1
  A1 --> N1
  A1 --> W1
  W1 --> N1
  W1 --> B1
  GHA -- "flyctl deploy --image" --> A1
  GHA -- "wrangler pages deploy" --> PG1
  GHA -- "pg_dump, age, upload" --> B1
```

Limits that shape it: Fly $5 monthly allowance and at most 3 machines, Neon 1 GB and 100 compute-hours with scale to zero after 5 minutes, R2 10 GB, Workers Free 100k requests a day, GitHub Actions about 2,000 minutes a month (D-006, D-007, D-023, research in [ops-researcher](../../results/ops-researcher.md)). Settings and secrets: [deployment.md](../operations/deployment.md).

### One VPS (later)

```mermaid
flowchart TB
  subgraph CF2["Cloudflare (unchanged)"]
    PG2["Pages SPA"]
    FN2["Pages Function /api/*, API_ORIGIN switched"]
    B2[("R2 watify-media")]
  end
  subgraph VPS["Hetzner x86 VPS, docker compose (infra/compose.prod.yaml)"]
    CA["Caddy: TLS"]
    A2["api"]
    W2["worker: always on"]
    P2[("postgres: same major + pgvector")]
  end
  FN2 --> CA
  CA --> A2
  A2 --> P2
  A2 --> W2
  W2 --> P2
  W2 --> B2
```

Web and audio never move, which is why the move is estimated at half a day to a day (D-006). Runbook: [vps-migration.md](../operations/vps-migration.md).

## Cross-cutting concerns

| Concern | Rule | Source |
|---|---|---|
| Configuration | pydantic-settings reads only environment variables; `.env.example` documents every variable; the worker on the VPS stays on by leaving `WORKER_EXIT_WHEN_IDLE_SECONDS` unset | plan.md § 1, § 2, D-006, D-015 |
| Logging | structlog JSON with a request id per request; presigned URLs are never logged | D-028, #4, #8 |
| Errors | RFC 9457 `application/problem+json`; Sentry in API, worker, web and Android with release = commit SHA and PII scrubbing | plan.md § 2, D-028, #50 |
| Health | `/healthz` (process up), `/readyz` (database reachable), `X-Release` header with the commit SHA | plan.md § 2, #4 |
| Security | argon2id, short JWTs plus rotating refresh tokens, first-party cookie through the proxy, rate limits on auth and posting, one visibility helper, private bucket with short-lived URLs, gitleaks, Semgrep, Trivy | D-022, D-023, D-027, #26 |
| Portability | Same Docker images locally, in CI and on every host; storage only through the S3 API; queue in Postgres; no provider SDK (no Neon serverless driver, no Fly Machines API, no hosted auth); aligned Postgres and pgvector versions | AGENTS.md, D-006 |
| Licensing boundary | Every Essentia import stays inside the analyzer module so a permissive analyzer can replace it | D-005, #11 |
| Contract | `backend/openapi.json` is exported by `python -m watify.export_openapi`; both clients are generated from it and never hand-edited | AGENTS.md, D-012, D-024, D-025 |
| Database changes | Alembic only, expand then contract, backward compatible for one release | AGENTS.md, D-014 |
| User-generated content | Every publishing feature ships with report, block, moderation hooks and terms acceptance | AGENTS.md, D-009, D-029 |

## Open questions

- Whether the Pages Function strips the `/api` prefix: the API answers `/healthz` locally (#2) while the deployed check is `/api/healthz` on the Pages domain (#47), which implies it does; #30 settles it.
- Worker machine size (shared-cpu-1x 1 GB or shared-cpu-2x 2 GB) waits for the spike's CPU and RAM measurements (#3); essentia CPU time per track is unconfirmed in research.
- Fly autostart of a stopped machine through Flycast, Procrastinate on Neon and cookie forwarding in the Pages Function are unconfirmed until the spike (#3).
