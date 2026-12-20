# Watify

Watify is an app for sharing and listening to music: upload tracks, stream them on the web and on Android, find music by genre, BPM and text, and get recommendations from your taste and listening history. It is a non-commercial MVP built by a small team and its AI coding agents, sized for under 1,000 users.

- Plan: [plan.md](plan.md)
- Documentation, requirements and architecture: [docs/README.md](docs/README.md)
- Decisions and their reasons: [docs/decisions-log.md](docs/decisions-log.md)
- How work is planned, split and closed: [AGENTS.md](AGENTS.md)
- How the whole system works, end to end: [How Watify works](#how-watify-works) below · [po polsku: README.pl.md](README.pl.md)

![Watify system map: the web SPA and the Android app call the Pages Function proxy on Cloudflare, which forwards to the FastAPI API on Fly.io; the API uses Postgres on Neon and wakes the worker; clients upload to and stream from R2 on presigned URLs; GitHub Actions deploys everything](docs/images/architecture.svg)

## Screenshots

![The Watify web app: search results with genre, style, BPM, plays and likes for each track, the side menu with playlists, and the player at the bottom with the waveform, speed and volume](docs/images/screenshots/web-search-player.png)

*Web, Polish interface: search results with genre, style and BPM from the analysis, and the player with the track's waveform.*

## Layout

| Folder | What it holds |
|---|---|
| [`backend/`](backend/README.md) | FastAPI API and audio analysis worker (Python 3.14, uv) |
| [`web/`](web/README.md) | React + Vite single-page app (TypeScript, pnpm) |
| [`android/`](android/README.md) | Android app (Kotlin, Jetpack Compose, Gradle) |
| [`infra/`](infra/README.md) | Deployment files: Fly.io, Cloudflare, VPS |
| `docs/` | Requirements, architecture, ADRs, plans |
| `.github/workflows/` | CI and deployment |

## Prerequisites

No Docker needed (D-031): GitHub Actions runs the database-backed tests and image builds, and deploys `main`.

- [uv](https://docs.astral.sh/uv/) for the backend (it installs Python 3.14 itself)
- Node.js 22+ with corepack for the web (pnpm is pinned in `web/package.json`)
- JDK 21 and Android Studio, only for Android work

## Quickstart

```sh
cd backend && uv sync && uv run pytest && cd ..
corepack pnpm --dir web install && corepack pnpm --dir web dev
```

### With Docker (optional)

If you have Docker and want the whole stack without installing Postgres, SeaweedFS or the analyzer models (D-056), run this from the repo root. Native commands above stay the default and nothing here is required.

```sh
docker compose up --build --wait   # Postgres 18 + pgvector, SeaweedFS, API, worker, web
```

The first build is slow (the worker image holds Essentia and its models). Then open http://localhost:5173 (web) or http://localhost:8000/docs (API). Account emails go to the API log: `docker compose logs api`.

| To | Run |
|---|---|
| Seed test data | `docker compose exec api python -m watify.seed`; add `-e SEED_PASSWORD='<choose one>'` after `exec` to sign in as `admin@example.com`, `uploader1@example.com` and the others ([local dev](docs/operations/local-dev.md#5-seed-data-you-can-sign-in-with)) |
| Run the backend tests against the stack | `docker compose run --rm tests` (extra arguments go to pytest; the first run installs the analysis group and fetches the analyzer models, so nothing skips; `TESTS_LIGHT=1` for a quick run without them) |
| Restart the worker after a code change | `docker compose restart worker` (the API and web reload on their own) |
| Stop, keeping data / dropping it | `docker compose down` / `docker compose down -v` |

Config is in `.env.compose` (placeholders only). To run next to a native setup, move the ports: `API_PORT`, `WEB_PORT`, `POSTGRES_PORT`, `S3_PORT` (shell variables or a git-ignored `.env`). `compose.yaml` is the shared base and `compose.override.yaml` the development parts, which Compose reads on its own.

Push to any branch and CI checks it; a green push to `main` deploys. See [CI/CD setup](docs/operations/ci-cd.md).

## Before your first commit

```sh
corepack pnpm --dir web install   # the prettier and eslint hooks use web's pinned tools
uvx pre-commit install            # run the hooks on every commit
uvx pre-commit run --all-files    # check the whole tree
```

The ktlint hook needs a JDK on `PATH`. Never commit `.env`, tokens or keys; `.env.example` holds placeholders only.

## How Watify works

An onboarding guide to the whole system: how the parts talk, where each feature lives and how to check it. Polish version: [README.pl.md](README.pl.md). The detailed references stay in [`docs/`](docs/README.md); this section links to them. Decision numbers such as D-023 point to [`docs/adr/`](docs/adr/) and [the decisions log](docs/decisions-log.md).

[Overview](#overview) · [How the parts talk](#how-the-parts-talk) · [Upload and conversion](#upload-and-conversion) · [The job queue](#the-job-queue) · [Audio analysis](#audio-analysis-essentia) · [Database](#database) · [Backend](#backend) · [Web](#web) · [Android](#android) · [CI/CD and tests](#cicd-and-tests) · [Where each feature lives](#where-each-feature-lives) · [Libraries](#libraries)

### Overview

Two clients, one API, one worker, one Postgres and one bucket.

The [system map](#watify) at the top shows the parts.

- **Every client request** goes client → Pages Function → API → Postgres.
- **Audio bytes** never pass through the API: clients upload to and stream from R2 directly, on short-lived presigned URLs.
- **Slow work** (transcoding, analysis, recommendations, clean-up) goes API → job row in Postgres → worker, which the API wakes only when there is work.

| Part | Technology | Hosted on (free tier now) | Config |
|---|---|---|---|
| Web SPA | React 19, Vite 8, TanStack Router + Query, Tailwind 4, Zustand | Cloudflare Pages | [`web/wrangler.toml`](web/wrangler.toml) |
| API proxy | Pages Function [`web/functions/api/[[path]].ts`](web/functions/api/%5B%5Bpath%5D%5D.ts) | Cloudflare Pages | `API_ORIGIN`, `PROXY_SHARED_SECRET` |
| Android | Kotlin 2.4, Compose M3, Media3, WorkManager, Retrofit | Signed APK on R2, offered on `/download` (D-096) | [`android/app/build.gradle.kts`](android/app/build.gradle.kts) |
| API | Python 3.14, FastAPI, SQLAlchemy 2 async, psycopg 3 | Fly.io `watify-api`, fra, 512 MB, stops when idle | [`infra/fly.api.toml`](infra/fly.api.toml) |
| Worker | Same Python code + ffmpeg + Essentia models, Procrastinate | Fly.io `watify-worker`, 1 GB, Flycast only, exits when idle | [`infra/fly.worker.toml`](infra/fly.worker.toml) |
| Database | PostgreSQL 18 + `vector`, `pg_trgm`, `unaccent`, `citext` | Neon Free (1 GB) | `DATABASE_URL`, `DATABASE_URL_UNPOOLED` |
| Object storage | S3 API (boto3) | Cloudflare R2 `watify-media` (10 GB); SeaweedFS locally and in CI | [`infra/r2-cors.json`](infra/r2-cors.json), [`infra/r2-lifecycle.json`](infra/r2-lifecycle.json) |
| Email | SMTP | Gmail SMTP for the closed beta (D-036); console mailer locally | `MAIL_BACKEND`, `SMTP_*` |
| Errors | Sentry | API, worker, web (no Android SDK yet) | `SENTRY_DSN` |

The rules that shape the code ([AGENTS.md](AGENTS.md)):

- **One contract.** [`backend/openapi.json`](backend/openapi.json) is exported from FastAPI; the web client (`web/src/api/generated/`) and the Android client (`android/api/`) are generated from it and never edited by hand. CI fails when any of the three drift.
- **Portability (D-006).** Configuration only from environment variables, storage only through the S3 API, the queue inside Postgres, no provider SDKs. Moving to one VPS ([runbook](docs/operations/vps-migration.md)) stays a half-day job.
- **Safe user content (D-009, D-029).** Everything users publish ships with reporting, blocking, moderation and terms acceptance; one visibility helper ([`backend/src/watify/visibility.py`](backend/src/watify/visibility.py)) filters every read.
- **Licensing boundary (D-005, D-103).** Essentia (AGPL) and its models (CC BY-NC-SA) are imported only inside `backend/src/watify/analysis/`, behind the `Analyzer` interface.

### How the parts talk

**The same-origin proxy (D-023).** Both clients call `https://<pages-domain>/api/…`. The Pages Function strips `/api`, forwards to `API_ORIGIN`, passes cookies through, never follows redirects (so audio never streams through it), turns Cloudflare's ray id into `X-Request-ID`, and sends the client IP as `X-Client-IP` signed with `X-Proxy-Secret` so the API's rate limits can trust it. In development Vite's dev server proxies `/api` to `localhost:8000` ([`web/vite.config.ts`](web/vite.config.ts)).

**Signing in (D-022).**

| | Web | Android |
|---|---|---|
| Access token | JWT, 15 min, kept in memory only | Same JWT |
| Refresh token | `HttpOnly; Secure; SameSite=Strict` cookie on `/api/auth` | In the JSON body (`X-Client: android`), stored in DataStore encrypted with an Android Keystore key |
| Attaching and refreshing | [`web/src/api/client.ts`](web/src/api/client.ts) adds the bearer, refreshes just before expiry, retries a GET once after a 401; [`web/src/lib/session.ts`](web/src/lib/session.ts) shares one silent refresh | `core/network/AuthInterceptor.kt` adds the bearer; `core/network/TokenRefresher.kt` refreshes after a 401 under a mutex |
| Google | Authorization code + PKCE: `/auth/google/start` → `/auth/google/callback` | Credential Manager ID token → `POST /auth/google/token` |

On the server, passwords are argon2id (pwdlib), JWTs are signed with PyJWT and rotate keys through `JWT_SIGNING_KEYS` + `JWT_ACTIVE_KID`, and refresh tokens rotate in families: reusing an old one revokes the whole family. A Google identity links to an account only when Google runs the mailbox (D-101).

**Playback (D-018).**

```mermaid
sequenceDiagram
  autonumber
  participant P as Player (audio element / ExoPlayer)
  participant API as API
  participant R2 as R2
  P->>API: GET /tracks/{id}/stream (Bearer)
  API->>API: visibility check (published, allowed, not blocked, not removed)
  API-->>P: JSON {url, expires_at}: presigned GET, 1 hour
  P->>R2: GET stream.m4a with Range
  R2-->>P: 206 Partial Content (more Ranges on seek)
  P->>API: POST /listens (start, then end with listened_ms)
```

The URL comes back as JSON rather than a redirect, because an `<audio>` element cannot send a bearer header and a followed redirect would pull audio through the proxy. The web flushes listen events on `pagehide` with a keepalive fetch (D-046); Android stores them in DataStore and sends them with WorkManager.

**Recommendations.** *More like this* (`GET /tracks/{id}/similar`, [`recs/similar.py`](backend/src/watify/recs/similar.py)): filtered HNSW nearest neighbours on the 1280-d Discogs-EffNet embedding, MMR for variety, at most two tracks per uploader (D-050). *For you* (`GET /me/recommendations`, [`recs/for_you.py`](backend/src/watify/recs/for_you.py)): a taste vector from likes (weight 3), completions (1) and skips (−0.5), halved every 30 days, blended with followed uploads, popular tracks in the onboarding genres and neighbours of recent likes; impressions are logged and clicks traced through the listen `source` (D-058, D-061).

**Search** (`GET /search`, [`search/service.py`](backend/src/watify/search/service.py)): the union of Postgres full-text search on `tracks.search_document`, trigram typo matching on unaccented titles and on artist names, tiered relevance, filters on the effective genre, BPM and key, users on the first page (D-020, D-049); clients search as you type (D-098). Details: [docs/architecture/search.md](docs/architecture/search.md).

### Upload and conversion

Audio is converted in two places: **optionally in the browser** (lossless, to send fewer bytes) and **always on the server** (to the stream format). Android converts nothing.

```mermaid
sequenceDiagram
  autonumber
  participant C as Client (web / Android)
  participant API as API
  participant DB as Postgres
  participant R2 as R2
  participant WK as Worker
  C->>API: POST /tracks/multipart (web) or POST /tracks (Android)
  API->>DB: insert track (draft) + finish_upload job (delayed)
  API-->>C: presigned PUT URL(s), 15 min
  C->>R2: PUT the file (web: 8 MiB parts, resumable)
  C->>API: PATCH /tracks/{id} (details), then POST /tracks/{id}/complete
  API->>R2: HEAD (at most 200 MB)
  API->>DB: status uploaded + process_track job, one transaction
  API->>WK: POST /wake (after commit)
  WK->>R2: GET original
  WK->>WK: ffprobe, loudness, gain + limiter to -14 LUFS, AAC, peaks, WebP covers
  WK->>R2: PUT stream.m4a, peaks.json, cover-512.webp, cover-256.webp
  WK->>DB: status ready (or published) + analyze_track job
  WK->>WK: Essentia on the original: BPM, key, genre, styles, embedding
  WK->>DB: track_analysis, embedding, search document
  C->>API: GET /tracks/{id} (polls until analysis_status is done)
```

**1. In the client**

| | Web ([`web/src/upload/`](web/src/upload/)) | Android (`android/app/src/main/java/app/watify/data/upload/`) |
|---|---|---|
| Checks at pick time | Audio type, not empty, 200 MB, 20 min ([`validate.ts`](web/src/upload/validate.ts)) | Audio type, not empty, 200 MB (`ui/upload/UploadValidation.kt`) |
| Conversion | 16- and 24-bit PCM WAV or AIFF → **FLAC** in a Web Worker ([`prepare.worker.ts`](web/src/upload/prepare.worker.ts), hand-written encoder in [`flac/`](web/src/upload/flac/)); samples and sample rate unchanged (D-090). Compressed files go as they are; if encoding fails the original is sent | None: the file goes byte for byte |
| Embedded cover | Read from the file ([`embedded-cover.ts`](web/src/upload/embedded-cover.ts), D-093) | Read from the file (`EmbeddedCovers.kt`) |
| Sending | `POST /tracks/multipart`, 8 MiB parts, two files at a time, keeps going across pages ([`manager.ts`](web/src/upload/manager.ts), D-077, D-080), resumes from a local copy ([`saved-uploads.ts`](web/src/upload/saved-uploads.ts), D-078) | `POST /tracks`, one presigned PUT (`OkHttpStoragePut.kt`), as foreground WorkManager work that survives closing the app |

**The 200 MB limit applies to what is sent, after the browser's conversion.** For a WAV or AIFF that the browser can encode, the size is not checked at pick time; the encoder stops when the FLAC passes 200 MB, and the result is checked again before the draft is made. If encoding is unavailable, the original WAV is checked instead. A 300 MB 24-bit WAV therefore usually passes on the web (as a 150–200 MB FLAC) but is refused on Android. The server checks again: the part plan is capped at `MAX_UPLOAD_BYTES` (200 MiB, [`domain/tracks.py`](backend/src/watify/domain/tracks.py)) and `complete` runs `HEAD` on the object.

**2. In the API** ([`api/routers/uploads.py`](backend/src/watify/api/routers/uploads.py) → [`tracks/service.py`](backend/src/watify/tracks/service.py), [`tracks/parts.py`](backend/src/watify/tracks/parts.py)): `complete` checks the size, moves the track `draft → uploaded`, inserts `process_track` in the same transaction and wakes the worker after the commit. If the client disappears after its PUT, the worker's delayed `tracks.finish_upload` job ([`tracks/arrival.py`](backend/src/watify/tracks/arrival.py)) finds the file and finishes the upload itself (D-074, D-082).

**3. In the worker: the real conversion** ([`tracks/processing.py`](backend/src/watify/tracks/processing.py), [`tracks/transcode.py`](backend/src/watify/tracks/transcode.py), [`tracks/covers.py`](backend/src/watify/tracks/covers.py), details in [docs/architecture/audio-pipeline.md](docs/architecture/audio-pipeline.md)):

1. Download the original; status `processing`.
2. `ffprobe`: an audio stream and at most 20 minutes, else `rejected` and the original is deleted.
3. One ffmpeg decode measures loudness (`ebur128`) and reads the waveform at the same time (D-081).
4. One gain to −14 LUFS plus a limiter, encoded to **AAC-LC 48 kHz stereo `.m4a`** with `+faststart`: 160 kbps for lossless sources and lossy ones at 160 kbps or more, 128 kbps for weaker lossy sources (D-072, D-090).
5. 1,000 waveform peaks with numpy, scaled by the same gain; covers to WebP 512 and 256 with Pillow.
6. Upload `stream.m4a`, `peaks.json`, `cover-512.webp`, `cover-256.webp`; status `ready` (or `published` with `publish_when_ready`) and `analyze_track` queued in the same transaction.

The original is temporary: it is deleted one hour after a successful analysis or seven days after a failed one. `stream.m4a` stays for playback and re-analysis.

Track states (`TrackStatus` and `ALLOWED` in [`domain/tracks.py`](backend/src/watify/domain/tracks.py), written only by `tracks.service.change_status`): `draft → uploaded → processing → ready → published`, with side exits `rejected`, `failed`, `held_for_review`, `removed`. Analysis is a job of its own (D-051): a track plays and can be published before its genre and BPM arrive, and a failed analysis never changes its status.

**Upload code map**

| Request | Web: where it is sent | Android: where it is sent | Backend handler in `api/routers/uploads.py` |
|---|---|---|---|
| `POST /tracks/multipart` | `manager.ts` → `createDraft` (called by `ensureDraft`) | – | `create_multipart_track` |
| `POST /tracks` | `manager.ts` → `createDraft` without multipart | `Uploader.kt` → `createDraft` | `create_track` |
| `POST /tracks/{id}/upload-parts` | `transfer.ts` → `listUploadParts` | – | `sign_parts` |
| `POST /tracks/{id}/renew-upload` | `transfer.ts` → `renew` | `Uploader.kt` → `renew` | `renew_upload` |
| `PUT` to R2 | `put.ts` → `putFile` (XMLHttpRequest, for progress), driven by `transfer.ts` → `sendMultipart` | `OkHttpStoragePut.kt`, driven by `Uploader.kt` → `send` | none: straight to R2 |
| `PATCH /tracks/{id}` | `manager.ts` → `updateTrack` | details go with `createDraft` | `update_track` |
| `POST /tracks/{id}/complete` | `manager.ts` → `completeTrackUpload` | `Uploader.kt` → `complete`, then `awaitReady` polls | `complete_upload` |

The SDK functions (`createMultipartTrack`, `completeTrackUpload`, …) are generated in `web/src/api/generated/sdk.gen.ts`; the Kotlin ones in `android/api/src/main/kotlin/app/watify/api/apis/UploadsApi.kt`. To watch an upload: browser DevTools → Network, filter `tracks`, and pick a file on `/upload`.

### The job queue

The queue is **Procrastinate on the same Postgres** (D-015, D-035): no Redis, no broker. Code: [`backend/src/watify/queue.py`](backend/src/watify/queue.py) and [`backend/src/watify/worker.py`](backend/src/watify/worker.py). Tables come from migration `0003`: `procrastinate_jobs` (one row per job: `task_name`, JSON `args`, `status`, `priority`, `scheduled_at`, `attempts`, `queueing_lock`), `procrastinate_events`, `procrastinate_workers`. Job states: `todo → doing → succeeded | failed` (also `cancelled`, `aborted`).

**Enqueue (`queue.enqueue`).** The job is inserted on the caller's connection, inside a savepoint of the caller's transaction:

- *Atomic*: the track's new status and its job commit together or not at all.
- *Deduplicated*: `idempotency_key` becomes Procrastinate's `queueing_lock` (`"<kind>:<key>"`); while one such job waits in `todo`, a second one is not added. Keys: track id for `process_track`, `analyze_track`, `finish_upload`; user id for `refresh_taste` and `delete_account`; analyzer version for `backfill_analysis`; `"cron"` for periodic jobs.
- *Delayed*: `delay` sets `scheduled_at` (used by `finish_upload`).

**Wake (`queue.enqueue_and_wake`).** A SQLAlchemy `after_commit` hook sends `POST {WORKER_WAKE_URL}/wake` once the outermost transaction commits (a rollback cancels it). One commit sends one wake, in the background. Timeout 2 s; on `503` or a connection error it retries after 0.5, 1 and 2 s (on Fly, the request itself starts a stopped machine). If all fail nothing is lost: the job waits for the next wake or the daily cron. `refresh_taste` wakes the worker only when the stored taste is older than 15 minutes.

**Run.** `python -m watify.worker` runs a Procrastinate worker (`concurrency=1`, LISTEN/NOTIFY on `DATABASE_URL_UNPOOLED` because Neon's pooler drops it, plus a 5 s poll) and a tiny HTTP server (`POST /wake`, `GET /healthz`). Jobs are locked with `SKIP LOCKED`; the highest priority runs first, then the oldest:

| Priority | Jobs | Why |
|---|---|---|
| 10 | `tracks.finish_upload` | A short arrival check must not wait behind processing |
| 1 | `tracks.process_cover` | Cover changed after upload |
| 0 | `tracks.process_track`, account deletion, cron jobs, `recs.refresh_taste` | Someone waits for the track to play |
| −10 | `tracks.analyze_track` | The track already plays (D-051, D-081) |
| −20 | `tracks.backfill_analysis` | Bulk re-analysis |

**Retries (`queue.Backoff`).** `min(300 s, base × 2ⁿ) × random(0.8–1.2)`; default base 5 s and 3 retries (four runs at most); `analyze_track` uses 30 s (30 → 60 → 120 s). After the last one the job is `failed`; `process_track` then marks the track `failed`, a failed analysis writes `track_analysis_failures`. Every task must be idempotent.

**Dead workers.** Procrastinate heartbeats every 10 s; at start and every 30 s the worker requeues `doing` jobs whose worker went silent.

**Idle exit.** With `WORKER_EXIT_WHEN_IDLE_SECONDS` set, the worker exits when nothing ran and no wake came for that long, nothing is in flight, and no `todo` job is due within 600 s. It first stops accepting wakes (`/wake` answers 503), checks the queue once more and only then exits, so a job enqueued at that moment gets a failed wake, the API retries and Fly starts a fresh machine. Unset (the VPS), the worker stays on.

**Periodic jobs.** [`cron.yml`](.github/workflows/cron.yml) calls `POST /internal/cron` daily at 03:17 UTC with `X-Cron-Secret`; the API enqueues `queue.PERIODIC_JOBS` and wakes the worker: prune finished jobs (7 days; `failed` stay), delete stale drafts (24 h), requeue `uploaded` and unanalysed tracks, delete expired originals, nightly listens roll-up and stats, requeue account deletions, lift suspensions (once a day), purge evidence and deleted tracks after 90 days, recompute every taste vector.

| Job | Code | What it does |
|---|---|---|
| `tracks.finish_upload` | `tracks/jobs.py`, `tracks/arrival.py` | Finishes an upload whose client went away |
| `tracks.process_track` | `tracks/jobs.py`, `processing.py`, `transcode.py`, `covers.py` | ffprobe, loudness, AAC, peaks, covers → `ready` |
| `tracks.analyze_track` | `tracks/analyze.py`, `analysis/` | BPM, key, genre and styles, embedding, search document |
| `tracks.process_cover` | `tracks/jobs.py`, `covers.py` | Resizes a cover changed after upload |
| `tracks.backfill_analysis` | `tracks/backfill.py` | Re-analyses tracks with a new analyzer version (D-060) |
| `recs.refresh_taste`, `recs.nightly` | `recs/jobs.py`, `recs/taste.py` | Taste vectors |
| `listens.nightly` | `engagement/jobs.py` | Closes open listens, rolls up `listen_daily`, `track_stats` |
| `accounts.*` | `accounts/deletion.py`, `accounts/suspensions.py` | Account deletion, evidence purge, suspensions |
| `search.reindex_*` | `search_index.py` | Rebuilds search documents |

### Audio analysis (Essentia)

[`backend/src/watify/analysis/essentia_analyzer.py`](backend/src/watify/analysis/essentia_analyzer.py) is the only Essentia import. It runs on the **original** file, not the AAC stream. Tracks up to 90 s are analysed whole; longer ones in three 30 s windows spread over the track, which bounds CPU time. Each window is decoded once to 44.1 kHz mono.

| Model / algorithm | Input | Output | Used for |
|---|---|---|---|
| **Discogs-EffNet** (`discogs-effnet-bs64-1.pb`, neural) | 16 kHz audio, ~2 s patches | A 1280-number vector per patch | The mean is the track's embedding (`halfvec(1280)`, HNSW): More like this and For you |
| **Genre Discogs400** (`genre_discogs400-discogs-effnet-1.pb` + labels `.json`, neural head) | The EffNet embeddings | A score for each of 400 Discogs styles (`Electronic---Techno`) | Mean scores, top 3 styles kept; the top-level genre (one of 15) is the top style's genre: browse, search filters, onboarding |
| **TempoCNN** (`deepsquare-k16-3.pb`, neural) | 11,025 Hz audio, ~12 s patches | Global BPM + probabilities | Second tempo estimate |
| RhythmExtractor2013 (`multifeature`, classic DSP) | 44.1 kHz | BPM + confidence | First tempo estimate |
| KeyExtractor (classic DSP) | 44.1 kHz | Key, scale, strength | Key filter |
| LoudnessEBUR128 (classic DSP) | 44.1 kHz | LUFS | Stored with the analysis |

Combining ([`analysis/base.py`](backend/src/watify/analysis/base.py)): **BPM** (`combine_tempo`) takes each estimator's median over the windows; if they agree within 4 % RhythmExtractor's finer value wins at full confidence; if one is double the other TempoCNN's value is kept, `octave_flag` is set and confidence halves (the owner can double or halve it through `track_overrides`); otherwise the more confident wins at a quarter of the confidence. **Key** (`pick_key`): the pair with the highest summed strength. **Styles** (`top_styles`): the best three. Results go to `track_analysis` and `track_embeddings_discogs_effnet`, keyed by (track, analyzer version), and the search document is refreshed.

Models are fetched by `python -m watify.analysis.models` from essentia.upf.edu and checked against pinned SHA-256 hashes ([`analysis/models.py`](backend/src/watify/analysis/models.py)); the worker image bakes them in. `ACTIVE_ANALYZER_VERSION` and the registry ([`analysis/registry.py`](backend/src/watify/analysis/registry.py)) choose the analyzer; tests use `tests/fake_analyzer.py` where Essentia has no wheels (Windows). The weights are CC BY-NC-SA 4.0: non-commercial use only (D-005).

### Database

One PostgreSQL 18 database: Neon Free in production, `pgvector/pgvector:pg18` in CI and Compose, a personal Neon branch for local development ([local dev](docs/operations/local-dev.md)). Access through SQLAlchemy 2 async on psycopg 3 ([`db.py`](backend/src/watify/db.py)). Schema changes go only through hand-written Alembic migrations in [`backend/src/watify/migrations/versions/`](backend/src/watify/migrations/versions/), backward compatible for one release (expand, then contract); the API's Fly `release_command` runs `alembic upgrade head` on every deploy. Full table reference: [docs/architecture/data-model.md](docs/architecture/data-model.md).

| Group | Tables | Notes |
|---|---|---|
| Accounts | `users`, `auth_identities`, `refresh_tokens`, `email_tokens`, `terms_versions`, `terms_acceptances` | Email is `citext`; refresh tokens stored as hashes in families |
| Tracks | `tracks`, `track_files`, `multipart_uploads`, `discarded_uploads` | `tracks.id` is also the storage prefix `tracks/{id}/` |
| Analysis | `track_analysis`, `track_analysis_failures`, `track_embeddings_discogs_effnet`, `track_overrides` | `halfvec(1280)` with an HNSW cosine index |
| Social | `likes`, `playlists`, `playlist_tracks`, `follows`, `comments`, `blocks` | Playlist positions kept contiguous in one locked transaction |
| Behaviour | `listen_events`, `listen_daily`, `track_stats`, `user_taste`, `rec_impressions`, `onboarding_genres` | Listen data is anonymised when an account is deleted |
| Moderation | `reports`, `moderation_actions`, `strikes`, `banned_identities`, `audit_log` | `banned_identities` keeps only an email hash |
| Queue | `procrastinate_jobs`, `procrastinate_events`, `procrastinate_periodic_defers`, `procrastinate_workers` | Procrastinate's schema, copied into migration 0003 |

Conventions (D-033): exposed ids are `uuid` defaulting to `uuidv7()` (built into PostgreSQL 18, which is why the CI image is `pg18`, the same major as Neon); status columns are `text` with a check constraint, never enums; every foreign key has an explicit `ON DELETE` so deleting a user leaves no row naming them. `tests/integration/test_migrations.py` compares the migrated database with `data-model.md`, so the doc cannot drift.

Storage layout (private bucket, only through [`storage.py`](backend/src/watify/storage.py); presigned URLs are never logged): per track `original` (temporary), `stream.m4a`, `peaks.json`, `cover-512.webp`, `cover-256.webp`; plus avatars, encrypted backups and `app/android/` (APKs and a version manifest).

**In short:** the API writes "what happened" and "what must be done" in one commit; the worker reads "what must be done" from the same database, does the heavy work and writes the result back; clients read the result through the API.

### Backend

[`backend/`](backend/README.md): Python 3.14 with uv. `watify.api.create_app()` builds settings, the engine, the JWT signer, rate limiter, Google client, mailer and storage client, installs problem+json handlers and the request-context middleware, and mounts one router per domain.

```
backend/src/watify/
├─ api/            create_app, middleware, pagination (keyset Page[T]), problems (RFC 9457)
│  └─ routers/     auth, google_auth, users, tracks, uploads, search, browse, recs, comments, playlists,
│                  engagement, follows, legal, moderation, admin, admin_users, internal (cron), app_release, health
├─ domain/         pure rules, no I/O: track states, recs maths, listens, moderation (80 % coverage gate)
├─ accounts/       register, login, verify, passwords, tokens, google, profile, export, deletion, roles,
│                  suspensions, rate limits, email texts in five languages
├─ tracks/         service (state changes), parts, arrival, processing, transcode, covers, analyze, backfill,
│                  editing, overrides, deletion, stats, jobs
├─ analysis/       Analyzer protocol, registry, EssentiaAnalyzer, model download and pinning
├─ recs/           for_you, similar, taste, impressions, evaluate (offline hit-rate), jobs
├─ search/, search_index.py, engagement/, playlists/, comments/, follows/, moderation/, legal/
├─ visibility.py   the one visibility condition every read uses
├─ queue.py        Procrastinate app, @task, enqueue_and_wake, periodic jobs
├─ worker.py       python -m watify.worker
├─ storage.py  mail.py  settings.py (env only)  logs.py (structlog JSON)  sentry.py  db.py
├─ seed.py  admin.py (CLI)  app_release.py  export_openapi.py
└─ migrations/     Alembic env + versions
```

| Router | Endpoints |
|---|---|
| auth, google_auth | `/auth/register`, `/verify`, `/login`, `/refresh`, `/logout`, `/password/forgot`, `/password/reset`, `/email/confirm`, `/terms`, `/google`, `/google/start`, `/google/callback`, `/google/token` |
| users | `GET/PATCH/DELETE /me`, `/me/avatar`, `/me/email`, `/me/password`, `/me/export`, `/account-deletion` |
| uploads | `POST /tracks`, `/tracks/multipart`, `/tracks/{id}/complete`, `/upload-parts`, `/renew-upload`, `/cover`, `/cover/complete`, `PATCH`/`DELETE /tracks/{id}` |
| tracks | `GET /tracks/{id}`, `/stream`, `/publish`, `/overrides`, `/me/tracks`, `/me/upload-quota` |
| browse, search | `/genres`, `/bpm-buckets`, `GET /tracks`, `/users/{id}/tracks`, `/search` |
| recs | `/me/recommendations`, `/me/onboarding-genres`, `/tracks/{id}/similar` |
| engagement | `PUT/DELETE /tracks/{id}/like`, `POST /listens`, `/me/likes`, `/me/history` |
| playlists | `/playlists` CRUD, `/tracks`, `/reorder`, `/me/playlists`, `/users/{id}/playlists` |
| follows, comments | `/users/{id}`, `/follow`, `/followers`, `/following`, `/me/feed`; `/tracks/{id}/comments`, `/comments/{id}` |
| moderation, admin | `/reports`, `/me/reports`, `/users/{id}/block`, `/me/blocks`; `/admin/moderation`, `/admin/moderation/{id}/actions`, `/admin/users`, `/admin/users/{id}/role`, `/admin/analysis/backfill` |
| legal, app, health, internal | `/legal/{doc}`, `/me/terms`; `/app/android`, `/app/android/apk`; `/healthz`, `/readyz`; `/internal/cron` |

Every error is `application/problem+json`; lists use keyset cursors; every response carries `X-Release` (the commit SHA) and a request id; registration (10/IP/hour), verification (20/IP/hour) and comments are rate-limited in memory. Catalogue and conventions: [docs/api/overview.md](docs/api/overview.md). Run the API with `uv run uvicorn --factory watify.api:create_app --reload` and open `http://localhost:8000/docs`.

### Web

[`web/`](web/README.md): React 19 + TypeScript strict, Vite 8, pnpm 12. Routing from files with TanStack Router ([`src/routes/`](web/src/routes/), generated `routeTree.gen.ts`), server state with TanStack Query ([`lib/queries.ts`](web/src/lib/queries.ts)), the player's state with Zustand, Tailwind 4 with shadcn-style components on Radix ([`components/ui/`](web/src/components/ui/)).

| Folder | What it holds |
|---|---|
| `src/routes/` | One file per page: `index` (home shelves), `search`, `browse`, `library`, `likes`, `history`, `upload`, `uploads`, `tracks.$trackId`, `users.$userId`, `playlists.$playlistId`, `settings`, `login`, `register`, `verify-email`, `forgot-password`, `reset-password`, `account-deletion`, `legal.$doc`, `download`, `admin.*`, `__root` (layout, side menu, player) |
| `src/player/` | One persistent `HTMLAudioElement` driven by `controller.ts`; queue and state in `store.ts`; `Waveform.tsx` from `peaks.json`; speed 0.5×–2×; listen events in `listens.ts` |
| `src/upload/` | `manager.ts` (uploads across pages), `transfer.ts` + `put.ts` (multipart PUTs), `saved-uploads.ts` (resume), `prepare.worker.ts` + `flac/` (FLAC encoder), `embedded-cover.ts`, `validate.ts` |
| `src/api/` | `client.ts` configures the generated client (`/api` base, bearer, refresh and retry); `generated/` is never edited |
| `src/lib/` | Session, queries, problem parsing, theme, search params, Google, Android download |
| `src/i18n/` | i18next with five locale files; `scripts/check-i18n.mjs` runs in lint |
| `src/safety/`, `src/admin/` | Report and block dialogs; moderator and admin tools (web only, D-094) |
| `functions/api/[[path]].ts` | The Pages Function proxy |
| `e2e/` | Playwright specs |

### Android

[`android/`](android/README.md): Kotlin 2.4, Compose Material 3, one activity, Navigation Compose. Application id `app.watify`, minSdk 26, target SDK 37. Two Gradle modules: `:app` and `:api` (the generated Retrofit client). Dependencies are wired by hand in `AppContainer.kt` (D-068). What the app must do against the API, rule by rule: [docs/mobile/android-contract.md](docs/mobile/android-contract.md).

```
android/
├─ api/src/main/kotlin/app/watify/api/   GENERATED from openapi.json (apis/UploadsApi.kt, TracksApi.kt…, models/)
├─ app/src/main/java/app/watify/
│  ├─ WatifyApp.kt       Application: creates the AppContainer
│  ├─ MainActivity.kt    the only activity: Compose, deep links
│  ├─ AppContainer.kt    manual DI: makes and connects everything (start here when lost)
│  ├─ core/              network (OkHttp, interceptors, TokenRefresher), session (Keystore-encrypted
│  │                     DataStore), errors (problem+json → text), settings
│  ├─ data/              one repository per area: account, tracks, upload, listens, history, home,
│  │                     playlists, profile, safety, social, users, legal, update
│  ├─ player/            WatifyPlaybackService (Media3), PlaybackEngine, TrackPreloader, AudioCache, queue/
│  └─ ui/                Compose screens + ViewModels per area, navigation/, theme/
├─ app/src/main/res/     values (EN), values-pl/-de/-fr/-es, values-night
├─ app/src/test/         JVM tests mirroring main, plus fakes/ and live/ (against a running API)
├─ app/src/screenshotTest/  Compose preview screenshots
├─ maestro/              E2E flows: login, playback, upload, discovery, safety
└─ scripts/              version-from-tag.sh, release.py, check-literals.sh
```

Every feature follows the same path: `ui/<area>/XxxScreen.kt` → `XxxViewModel.kt` → `data/<area>/DefaultXxxRepository.kt` → `api/apis/XxxApi.kt` (Retrofit) → OkHttp with the interceptors in `core/network/` → `/api`.

| Area | Where (under `app/src/main/java/app/watify/`) |
|---|---|
| Start and navigation | `WatifyApp.onCreate`, `AppContainer`, `MainActivity.onCreate`; routes in `ui/navigation/Routes.kt` (`HomeRoute`, `TrackRoute(id)`, `UploadRoute`…), which screen each opens in `ui/navigation/WatifyNavHost.kt` |
| Network and session | `core/network/Network.kt` (OkHttp + Retrofit, `WatifyApi`), `AuthInterceptor.kt` (bearer; `ClientHeaderInterceptor` sends `X-Client: android`; `TermsInterceptor`), `TokenRefresher.accessAfter`, `core/session/DataStoreSessionStore.kt` + `KeystoreTokenCipher.kt` |
| Accounts | `data/account/DefaultAccountRepository.kt`, `ui/account/` |
| Upload | `ui/upload/UploadViewModel` (`onAudioPicked`, `submit`) → `data/upload/Uploads.kt` (`start`) → `UploadWorker.doWork` → `Uploader.run`: `createDraft`, `renew`, `send`, `complete`, `awaitReady` |
| Playback | `player/WatifyPlaybackService.kt` (ExoPlayer in a `MediaSessionService`), `PlaybackEngine.kt`, `TrackPreloader.kt`, `MediaControllerMusicPlayer.connect`, `ui/player/` (mini player, swipe between tracks) |
| Listens | `data/listens/Listens.kt`: `ListenRecorder`, `ListenSender.flush`, `ListenWorker` |
| Updates (D-096) | `data/update/`, `ui/update/`: the app checks `/app/android` and offers the new APK |

**How to check Android work** (commands in [android/README.md](android/README.md)):

1. Tests without a device, in `android/`: `./gradlew :app:testDebugUnitTest` (one area: `--tests 'app.watify.data.upload.*'`); what CI runs: `./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug`. Tests mirror the main paths (`UploaderTest.kt` for `Uploader.kt`); the report is `app/build/reports/tests/testDebugUnitTest/index.html`.
2. On a phone or emulator against the local stack: `docker compose up --wait` in the root, `adb reverse tcp:8000 tcp:8000 && adb reverse tcp:8333 tcp:8333`, `./gradlew :app:installDebug`. A debug build calls `http://localhost:8000/`; another server with `-Pwatify.apiUrl=https://…/api/`. Emails are in `docker compose logs api`.
3. Network traffic: the app has no HTTP logging, so use Android Studio → App Inspection → **Network Inspector**, or follow `docker compose logs -f api`.
4. Background work (uploads, listens): App Inspection → **Background Task Inspector** shows WorkManager jobs and retries.
5. Logs: `adb logcat --pid=$(adb shell pidof app.watify)`. Debugger: open `android/` in Android Studio, set a breakpoint (for example in `Uploader.run`) and run with Debug.
6. Against a real API and end to end: the `app.watify.live` tests (own Compose project on ports 8001/8334) and the Maestro flows; both are documented in [android/README.md](android/README.md).
7. After an API change: `./gradlew :api:generateApiClient` as a call of its own, then commit the result; CI fails if the generated client differs.

### CI/CD and tests

No Docker on developer machines (D-031): GitHub Actions runs everything that needs Postgres, S3 or image builds, and deploys what changed after a green push to `main`. Setup and secrets: [docs/operations/ci-cd.md](docs/operations/ci-cd.md); strategy: [docs/testing/strategy.md](docs/testing/strategy.md).

**[`ci.yml`](.github/workflows/ci.yml)**: on every push to any branch, and weekly (Monday 02:17 UTC).

| Job | When | What it does |
|---|---|---|
| `prepare` | Always | `.github/scripts/ci-decide.sh` decides which parts changed (tested by `test-decide.sh`); a *verified merge* on `main` skips parts already green on the branch (D-057). Security scans: **gitleaks** (secrets in pushed commits), **Semgrep** (`p/python`, `p/typescript`, `p/react`; any finding fails), **Trivy** (HIGH/CRITICAL fixable vulnerabilities in lockfiles), **oasdiff** (breaking API changes against `main`) |
| `backend` | Backend changed | Postgres `pgvector:pg18` service + SeaweedFS + ffmpeg + Essentia models (SHA-checked, cached). `ruff` lint and format, `pyright` strict, `export_openapi --check`, migrations up → down → up, seed twice (idempotent), **unit tests** with an 80 % coverage gate on `watify.domain`, **integration tests** (a skipped one fails: `WATIFY_REQUIRE_INTEGRATION=1`), and **benchmarks** on 10,000 seeded tracks (search p95 < 200 ms, similar p95 < 100 ms) when search, recs or the seed change and weekly |
| `web` | Web changed | `pnpm lint` (ESLint, i18n keys, asset links) + Prettier, `typecheck`, `check:api` (the generated client matches the contract), Vitest, build |
| `web-e2e` | Web or backend changed | Starts the real API and worker natively on Postgres and SeaweedFS; WAV → FLAC round-trip check; **Playwright** in Chromium; **Schemathesis** fuzzes every operation (50 examples each, seed 41, stateful phase follows created ids) and fails on any 5xx |
| `images` | Dockerfiles, locks or compose changed; weekly | Builds the API image (checks `/healthz` returns the commit in `X-Release`) and the worker image, starts the Compose stack, seeds twice, uploads a fixture until it is ready and analysed ([`infra/compose/smoke.py`](infra/compose/smoke.py)) |
| `android` | Android changed | String-literal check, release-script tests, generated client matches `openapi.json`, then `./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug` |
| `ci-gate` | Always | Green only when every requested job passed and every other was skipped: **the one check to read**. No branch protection on the private free plan, so merge only on a green `ci-gate` (D-032, D-040) |

What the test suites cover:

- **Backend unit** (`backend/tests/unit/`, no services): track state machine and upload rules, transcoder parsing and peak bins, tempo combining and key picking, queue retries, wakes and the idle-exit decision, MMR and the per-uploader cap, taste weights, tokens, passwords, rate limits, Google ID-token checks, visibility conditions as SQL, comment filter, search query building, offline migration SQL against `data-model.md`, `domain` purity, legal texts, Android release manifest, settings, logging, problem+json, pagination.
- **Backend integration** (`backend/tests/integration/`, real Postgres + S3 + ffmpeg + Essentia): uploads, multipart recovery, server-finished uploads, editing, deletion; the real transcoder (−14 LUFS ± 1, AAC, 1,000 peaks, `/stream` with Range); analysis as its own job; **the analyzer on CC0 fixtures** (BPM ± 2 or octave-flagged, expected genre); backfill; auth with refresh rotation and reuse detection; Google sign-in with a fake Google; profile, account deletion and export; playlists, comments, follows, likes and listens, browse, search, recommendations and the offline evaluation (hit-rate@10 beats popularity on 500 synthetic listeners); moderation and visibility; the schema against `data-model.md`; the queue end to end; storage; seed.
- **Web unit** (`web/src/**/*.test.ts(x)`, Vitest in jsdom): player store and controller, queue, speed, listens, upload manager and resume, the FLAC encoder, validation, embedded covers, components, session refresh.
- **Web E2E** (`web/e2e/`, Playwright): register and verify through the emailed link; upload with cover, publish and analysis; sending from pick time, several files and the quota, resuming a draft, sign-out stops transfers; embedded covers; My uploads; the player across pages and the queue; waveform seek; history; search → BPM filter → like → playlist → follow → feed; playlist reorder, share and privacy; change password; report, moderate and block; account deletion; Android `/download` redirects; the phone menu.
- **Android unit** (`android/app/src/test/`, JUnit, Turbine, MockWebServer, hand-written fakes): token refresh, API calls and errors, every repository, the uploader and storage PUT, the playback engine, queue, preloader and listen tracking, every ViewModel, colour contrast (WCAG AA).
- **Not in CI**: Maestro flows (`android/maestro/`) and the `live` Android tests (by hand, before releases), Compose screenshot tests, the k6 load test ([`load.yml`](.github/workflows/load.yml), manual).

**Other workflows**

| Workflow | Trigger | What it does |
|---|---|---|
| [`deploy.yml`](.github/workflows/deploy.yml) | CI completed on `main`; or by hand with a SHA (rollback) | `preflight` checks secrets and what is live; `api` stages secrets and `flyctl deploy` (the release command migrates); `worker` deploys the Flycast-only app; `web` builds and `wrangler pages deploy`; `smoke` checks that `/api/healthz` on Pages reports the new commit. Only changed parts deploy (`deploy-decide.sh`) |
| [`cron.yml`](.github/workflows/cron.yml) | Daily 03:17 UTC | `POST /internal/cron` |
| [`android-release.yml`](.github/workflows/android-release.yml) | Tag `android-vX.Y.Z` | Gates (tag format, secrets, commit on `main`, `ci-gate` green, version above the published one), signed APK, `apksigner` check, upload to R2, manifest last ([docs/operations/android-release.md](docs/operations/android-release.md)) |
| [`load.yml`](.github/workflows/load.yml) | Manual | k6 against an API started in the job (D-064) |

### Where each feature lives

Backend paths are under `backend/src/watify/`, web under `web/src/`, Android under `android/app/src/main/java/app/watify/`.

| Feature | Backend | Web | Android |
|---|---|---|---|
| Email and password accounts | `accounts/service.py`, `passwords.py`, `tokens.py`, `ratelimit.py`, `api/routers/auth.py`, `mail.py` | `routes/login`, `register`, `verify-email`, `forgot-password`, `reset-password`, `lib/session.ts` | `ui/account/`, `data/account/`, `core/session/` |
| Google sign-in | `accounts/google.py`, `api/routers/google_auth.py` | `auth/GoogleButton.tsx`, `GoogleReturn.tsx`, `lib/google.ts` | `data/account/GoogleIdTokens.kt` |
| Profile, export, deletion | `accounts/profile.py`, `export.py`, `deletion.py`, `api/routers/users.py` | `routes/settings.tsx`, `account/` | `ui/settings/`, `data/profile/` |
| Upload | `api/routers/uploads.py`, `tracks/service.py`, `parts.py`, `arrival.py`, `editing.py`, `storage.py` | `upload/manager.ts`, `transfer.ts`, `put.ts`, `prepare.worker.ts`, `flac/`, `routes/upload.tsx`, `uploads.tsx` | `data/upload/`, `ui/upload/` |
| Processing | `tracks/jobs.py`, `processing.py`, `transcode.py`, `covers.py` | – | – |
| Analysis and corrections | `analysis/`, `tracks/analyze.py`, `backfill.py`, `overrides.py` | `components/analysis-note.tsx`, `upload/corrections.tsx` | `ui/track/TrackEditDialogs.kt` |
| Playback | `api/routers/tracks.py` (`/stream`), `storage.py` | `player/controller.ts`, `store.ts`, `Player.tsx`, `Waveform.tsx` | `player/`, `ui/player/` |
| Likes, listens, history | `engagement/service.py`, `api/routers/engagement.py` | `player/listens.ts`, `lib/track-likes.ts`, `routes/likes.tsx`, `history.tsx` | `data/listens/`, `data/history/`, `ui/social/LikeButton.kt`, `ui/history/` |
| Search | `search/service.py`, `search_index.py`, `api/routers/search.py` | `search/SearchPage.tsx`, `components/SearchBox.tsx`, `SearchForm.tsx`, `filters.tsx` | `ui/search/` |
| Browse by genre and BPM | `api/routers/browse.py` | `routes/browse.tsx`, `lib/bpm-range.ts` | `ui/browse/` |
| Recommendations | `recs/`, `domain/recs.py`, `api/routers/recs.py` | `components/Shelf.tsx`, `routes/index.tsx`, `account/Personalisation.tsx` | `ui/home/`, `data/home/` |
| Playlists | `playlists/service.py`, `api/routers/playlists.py` | `playlists/`, `routes/playlists.$playlistId.tsx` | `ui/playlists/`, `data/playlists/` |
| Follows and feed | `follows/service.py`, `api/routers/follows.py` | `lib/follow.ts`, `routes/users.$userId.tsx` | `ui/profile/`, `data/users/` |
| Comments | `comments/service.py`, `api/routers/comments.py` | `components/Comments.tsx` | `ui/social/CommentsSection.kt` |
| Reports, blocks, moderation | `moderation/`, `visibility.py`, `api/routers/moderation.py`, `admin.py`, `admin_users.py`, `admin.py` (CLI) | `safety/`, `admin/`, `routes/admin.*` | `ui/safety/ReportDialog.kt`, `ui/settings/MyReportsScreen.kt` |
| Terms and legal texts | `legal/`, `api/routers/legal.py` | `routes/legal.$doc.tsx`, `components/TermsPrompt.tsx` | `ui/legal/`, `ui/account/TermsDialog.kt` |
| Android download and update | `app_release.py`, `api/routers/app_release.py` | `download/DownloadPage.tsx`, `lib/android-download.ts` | `data/update/`, `ui/update/` |
| Languages | `accounts/email_texts.py`, `locales.py` | `i18n/locales/*.json` | `res/values-*/strings.xml` |
| Periodic jobs | `api/routers/internal.py`, `queue.py` | – | – |

### Libraries

| Backend (uv, [`pyproject.toml`](backend/pyproject.toml)) | Web (pnpm, [`package.json`](web/package.json)) | Android ([`libs.versions.toml`](android/gradle/libs.versions.toml)) |
|---|---|---|
| fastapi, uvicorn | react, react-dom 19 | Kotlin 2.4, AGP 9.5, Compose BOM + Material 3 |
| pydantic-settings | @tanstack/react-router (+ router-plugin) | AndroidX core, appcompat, activity-compose, lifecycle |
| sqlalchemy[asyncio] 2, psycopg 3 | @tanstack/react-query | navigation-compose |
| alembic | zustand | Media3: exoplayer, session, datasource-okhttp, database |
| procrastinate 3.12 | tailwindcss 4, @tailwindcss/vite, clsx, tailwind-merge, class-variance-authority | WorkManager |
| boto3 | @radix-ui/react-slot, react-label | Retrofit 3, OkHttp 5, kotlinx-serialization |
| pwdlib[argon2], pyjwt[crypto] | i18next, react-i18next, language detector | DataStore preferences |
| httpx2, email-validator | @sentry/react | Coil 3 |
| numpy, pillow | Fonts: Figtree, Bricolage Grotesque | Credential Manager + googleid |
| structlog, sentry-sdk[fastapi] | Build: vite 8, typescript 6, @hey-api/openapi-ts | reorderable |
| essentia-tensorflow (group `analysis`, Linux x86_64 and macOS) | Quality: eslint 10, typescript-eslint, prettier | kotlinx-coroutines, desugar_jdk_libs |
| System: ffmpeg / ffprobe in the worker image | Tests: vitest, Testing Library, jsdom, @playwright/test | openapi-generator (Gradle plugin) |
| Dev: pytest, pytest-cov, ruff, pyright, boto3-stubs | Deploy: wrangler | Tests: JUnit 4, Turbine, MockWebServer, coroutines-test, screenshot testing, Maestro |

## License

The whole repository is licensed under the [GNU Affero General Public License, version 3 or later](LICENSE) (AGPL-3.0-or-later). Watify stays non-commercial (D-103).

It uses these third-party components; details and links are in [docs/third-party-licenses.md](docs/third-party-licenses.md), which the web and Android apps also show:

- Essentia (AGPL-3.0), by MTG-UPF, for audio analysis.
- The Essentia Discogs-EffNet, Genre Discogs400 and TempoCNN model weights (CC BY-NC-SA 4.0): non-commercial use only, which is why Watify cannot earn money without a new decision.
- FFmpeg from Debian (GPL-2.0-or-later), run as a separate program.
