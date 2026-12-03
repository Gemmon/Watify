# Issue split for plan.md

- Plan: [plan.md](../../plan.md) (2026-11-22). Split with `split-plan` ([.agents/skills/split-plan/SKILL.md](../../.agents/skills/split-plan/SKILL.md)).
- Destination: GitHub issues on `Gemmon/Watify` (D-008). Published only after the user's yes; the Issue column then links each published issue. After publishing, GitHub is the source of truth for issue state; this file is the approved split.
- Published 2026-11-22 as Gemmon/Watify issues #1 to #53; every GitHub number equals its draft number, so the references below are the real issue numbers. `Depends on` (inside the bodies) is ordinary ordering inside the team. `Waits on` marks a step that needs someone outside the team (the owner, Google); `Blocked by` marks the issues that cannot start before such a step is done. Added 2026-12-03: #57, the account part of the spike split out of #3 (GitHub numbers 54 to 56 are pull requests).
- Revised 2026-12-03 after the PR #54 review and D-031 (no Docker on developer machines): dependency fixes (#5, #9, #10, #11, #12, #16, #19, #20, #22, #24, #34, #39, #41, #44, #47, #48, #50, #51, #53), the #21/#26 cycle removed by narrowing #26, the terms core moved from #27 into #14, the spike split so its local part (#3) needs no accounts, compose-based steps (#2, #7, #30, #40, #42, #43, #44, #51) moved to native runs and CI, and the security fixes (stream URL as JSON, Android refresh token, Google linking, SameSite=Lax state cookie, trusted client IP, worker shutdown, listen events start/end). GitHub issue bodies are updated from this file.
- Worker models, one line each: **claude-opus-5-5** for logic where mistakes are costly (security, concurrency, data model, audio ML, recommendations, deploy); **claude-sonnet-5-5** for CRUD endpoints, screens, tests and configuration; **claude-haiku-5-5** for mechanical configuration; **owner** for steps only a human with the accounts can do.

| # | Title | Source | Done when | Waits on | Blocked by | Worker | Issue |
|---|---|---|---|---|---|---|---|
| 1 | Monorepo skeleton and conventions | plan.md § 1 | The repo has `backend/`, `web/`, `android/`, `infra/` each with a README, plus `.editorconfig`, `.gitignore` and `.env.example`, and `pre-commit run --all-files` passes on a clean clone. | | | claude-sonnet-5-5 · medium | [#1](https://github.com/Gemmon/Watify/issues/1) |
| 2 | Local development without Docker | plan.md § 1 | Following `docs/operations/local-dev.md` on a clean clone, a developer gets a personal Neon branch, `uv run --env-file ../.env.local uvicorn --factory watify.api:create_app` answers `/readyz` with 200, and a verification email from the console mailer shows its link in the API log. | | | claude-sonnet-5-5 · medium | [#2](https://github.com/Gemmon/Watify/issues/2) |
| 3 | Spike, local part: essentia, Procrastinate, GitHub limits | plan.md § 1 | `docs/spikes/001-free-tier.md` records assumptions 1, 5, 7 and 8 below as confirmed or refuted, each with the command or page used and measured numbers, and every refuted one has a new row in `docs/decisions-log.md`. | | | claude-opus-5-5 · high | [#3](https://github.com/Gemmon/Watify/issues/3) |
| 4 | FastAPI application skeleton | plan.md § 2 | `uv run pytest` in `backend/` passes with tests for `/healthz`, `/readyz` and the problem+json error format, and `uv run python -m watify.export_openapi` writes `backend/openapi.json`. | | | claude-sonnet-5-5 · medium | [#4](https://github.com/Gemmon/Watify/issues/4) |
| 5 | Postgres job queue and on-demand worker | plan.md § 2 | An integration test enqueues a job through `enqueue_and_wake()`, the woken worker runs it exactly once, a failing job is retried with backoff and ends `failed` after the limit, and the worker exits after `WORKER_EXIT_WHEN_IDLE_SECONDS`. | | | claude-opus-5-5 · high | [#5](https://github.com/Gemmon/Watify/issues/5) |
| 6 | Database schema v1 and Alembic baseline | plan.md § 3 | Against the `pgvector/pgvector` image, `alembic upgrade head`, `alembic downgrade base` and `alembic upgrade head` all succeed in CI, and `docs/architecture/data-model.md` lists the same tables. | | | claude-opus-5-5 · high | [#6](https://github.com/Gemmon/Watify/issues/6) |
| 7 | Seed data and audio test fixtures | plan.md § 3 | `uv run python -m watify.seed` (against a Neon dev branch locally, and the Postgres service in CI) creates the documented users and tracks, the fixture generator produces click tracks at 90, 120, 128 and 174 BPM, and every non-generated fixture has an entry in `backend/tests/fixtures/LICENSES.md`. | | | claude-sonnet-5-5 · low | [#7](https://github.com/Gemmon/Watify/issues/7) |
| 8 | Object storage adapter and bucket configuration | plan.md § 4 | An integration test against SeaweedFS (a service container in CI) uploads through a presigned PUT and reads back through a presigned GET with a Range header that returns HTTP 206, and `infra/r2-cors.json` and `infra/r2-lifecycle.json` exist. | | | claude-sonnet-5-5 · medium | [#8](https://github.com/Gemmon/Watify/issues/8) |
| 9 | Upload API and track state machine | plan.md § 4 | API tests cover draft to uploaded to processing to ready to published, the rejected paths (over 200 MB, not audio, expired upload URL) and the per-user daily quota. | | | claude-opus-5-5 · high | [#9](https://github.com/Gemmon/Watify/issues/9) |
| 10 | Transcoding, loudness, peaks and stream endpoint | plan.md § 4 | A worker test turns a fixture WAV into an `.m4a` that ffprobe reports as AAC-LC near 160 kbps with integrated loudness -14 ± 1 LUFS and a 1,000-value peaks JSON, and `GET /tracks/{id}/stream` returns JSON with a presigned URL that serves the file with Range support, and refuses a private track to anyone but its owner. | | | claude-opus-5-5 · medium | [#10](https://github.com/Gemmon/Watify/issues/10) |
| 11 | Analyzer interface and Essentia analyzer | plan.md § 5 | On the fixtures the analyzer reports BPM within ± 2 of each click track (or exactly half or double with the octave flag set), each CC0 genre fixture gets the top-level genre recorded for it in `LICENSES.md`, and every stored analysis row carries analyzer, model_id and model_version. | | | claude-opus-5-5 · high | [#11](https://github.com/Gemmon/Watify/issues/11) |
| 12 | Duplicate and known-recording detection | plan.md § 5 | Uploading a fixture twice, and a re-encoded MP3 copy of it, puts the second and third uploads in `held_for_review` with the matched track id, a different fixture passes, and the AcoustID lookup is skipped cleanly when no key is set. | | | claude-sonnet-5-5 · high | [#12](https://github.com/Gemmon/Watify/issues/12) |
| 13 | Re-analysis and model-version backfill | plan.md § 5 | A test runs the backfill with a fake analyzer v2 over seeded tracks, v1 and v2 rows coexist, and switching `ACTIVE_ANALYZER_VERSION` makes the shared analysis read helper and browse (#23) return v2; search and recommendations use the same helper when they land. | | | claude-sonnet-5-5 · medium | [#13](https://github.com/Gemmon/Watify/issues/13) |
| 14 | Email and password accounts | plan.md § 6 | API tests cover register with terms acceptance (stored per user and terms version), email verification via a link captured from the console mailer, login, refresh rotation, refresh reuse revoking the token family, logout, password reset, and HTTP 429 from the rate limits. | | | claude-opus-5-5 · high | [#14](https://github.com/Gemmon/Watify/issues/14) |
| 15 | Sign in with Google on web and Android | plan.md § 6 | Tests with a mocked Google JWKS accept valid ID tokens for the web and Android client ids and reject wrong audience, expired and unverified-email tokens, a verified Google email links to an existing account only when that account's email is verified and otherwise takes the account over (password cleared, all sessions revoked), and a real Google login works on the deployed site. | | #17 | claude-opus-5-5 · high | [#15](https://github.com/Gemmon/Watify/issues/15) |
| 16 | Profile, account deletion and data export | plan.md § 6 | An API test deletes a user who has tracks, comments, likes, playlists and follows, after which no row references the user except anonymised listen events and their storage objects are gone, and `GET /me/export` returns their data as JSON. | | | claude-sonnet-5-5 · high | [#16](https://github.com/Gemmon/Watify/issues/16) |
| 17 | Google OAuth consent screen and client ids | plan.md § 6 | The owner confirms in the issue that the Google Cloud consent screen is configured and web and Android OAuth client ids exist (Android with debug and upload-key SHA-1), stored as the named GitHub secrets. | owner | | owner | [#17](https://github.com/Gemmon/Watify/issues/17) |
| 18 | Likes and listen events | plan.md § 7 | API tests cover like, unlike and list, batched start and end listen events with idempotency keys where a resent batch is not counted twice, play counts that count only listens of 30 seconds or more, and the roll-up of events older than 180 days. | | | claude-sonnet-5-5 · medium | [#18](https://github.com/Gemmon/Watify/issues/18) |
| 19 | Playlists | plan.md § 7 | API tests cover create, rename, delete, add, remove, reorder with contiguous positions, public and private visibility, and blocked users not seeing each other's playlists. | | | claude-sonnet-5-5 · medium | [#19](https://github.com/Gemmon/Watify/issues/19) |
| 20 | Follows and new-uploads feed | plan.md § 7 | API tests cover follow, unfollow, follower and following lists, and a feed of followed users' newly published tracks, newest first, with keyset pagination. | | | claude-sonnet-5-5 · medium | [#20](https://github.com/Gemmon/Watify/issues/20) |
| 21 | Comments | plan.md § 7 | API tests cover posting after terms acceptance, one level of replies, editing and deleting own comments, track owners deleting comments on their tracks, word-filter rejection, rate limiting and hiding comments of blocked users. | | | claude-sonnet-5-5 · medium | [#21](https://github.com/Gemmon/Watify/issues/21) |
| 22 | Search with typo tolerance and filters | plan.md § 8 | On seeded data, tests find tracks by title, artist and tag, find `techno` tracks for the query `tehcno`, filter exactly by genre and BPM range, never return blocked users' or removed tracks, and a benchmark over 10,000 seeded tracks shows p95 under 200 ms. | | | claude-sonnet-5-5 · high | [#22](https://github.com/Gemmon/Watify/issues/22) |
| 23 | Genre and BPM browse with uploader corrections | plan.md § 8 | `GET /genres` returns the 15 top-level genres with styles and counts matching seed data, `GET /tracks` filters by genre and BPM range, and an uploader override of genre or BPM (including double and half) is shown instead of the analysis. | | | claude-sonnet-5-5 · medium | [#23](https://github.com/Gemmon/Watify/issues/23) |
| 24 | More like this | plan.md § 9 | On seed data, similar-track results are the embedding nearest neighbours after MMR re-ranking, never include unpublished or blocked content or the caller own tracks, hold at most 2 tracks per uploader in the top 10, and p95 is under 100 ms for 10,000 tracks. | | | claude-opus-5-5 · high | [#24](https://github.com/Gemmon/Watify/issues/24) |
| 25 | For you, taste profile and offline evaluation | plan.md § 9 | The offline evaluation script on synthetic listening sessions reports hit-rate@10 above the popularity baseline, a new user with onboarding genres gets 20 recommendations, and impressions and clicks are logged. | | | claude-opus-5-5 · high | [#25](https://github.com/Gemmon/Watify/issues/25) |
| 26 | Reporting, blocking and moderation queue | plan.md § 10 | API tests cover reports on tracks, comments, playlists and users, admin remove and restore of tracks, comments and playlists, clearing a profile's bio and avatar, strike recording and the third upheld copyright strike banning uploads, `python -m watify.admin promote`, and the visibility helper hiding blocked users and removed content both ways; held-for-review tracks appear in the queue. Each read path (#19 to #25) tests its own filtering. | | | claude-sonnet-5-5 · high | [#26](https://github.com/Gemmon/Watify/issues/26) |
| 27 | Draft legal texts and terms versioning | plan.md § 10 | Drafts of the terms of use, privacy policy and copyright and takedown policy exist in `docs/legal/`, `GET /legal/{doc}` serves the current version, and a test shows a new terms version blocks posting until the user accepts it. | | | claude-sonnet-5-5 · medium | [#27](https://github.com/Gemmon/Watify/issues/27) |
| 28 | Owner approves legal texts | plan.md § 10 | The owner comments in the issue that the terms, privacy policy and takedown policy are approved and names the contact email to publish. | owner | | owner | [#28](https://github.com/Gemmon/Watify/issues/28) |
| 29 | Licensing review before opening beyond the team | plan.md § 10 | The owner adds a row to `docs/decisions-log.md` stating whether Watify stays non-commercial and closed, swaps to permissive models, or licenses the Essentia models, including the AGPL decision for the worker source. | owner | | owner | [#29](https://github.com/Gemmon/Watify/issues/29) |
| 30 | Web app skeleton, auth screens and API proxy | plan.md § 11 | `pnpm lint`, `pnpm typecheck`, `pnpm test` and `pnpm build` pass in `web/`, the generated client matches `backend/openapi.json`, and a Playwright smoke test in CI registers, verifies through the console mailer's link and logs in through the `/api` proxy. | | | claude-sonnet-5-5 · medium | [#30](https://github.com/Gemmon/Watify/issues/30) |
| 31 | Persistent web audio player | plan.md § 11 | A Playwright test starts a track, navigates across three pages while playback continues, uses next and previous on a queue, and the API receives start and end listen events. | | | claude-opus-5-5 · medium | [#31](https://github.com/Gemmon/Watify/issues/31) |
| 32 | Web upload flow | plan.md § 11 | A Playwright test uploads a fixture with title and cover, sees upload progress, waits for status ready, sees BPM, key and genre, and corrects genre and BPM. | | | claude-sonnet-5-5 · medium | [#32](https://github.com/Gemmon/Watify/issues/32) |
| 33 | Web discovery: home, search, browse, track and profile pages | plan.md § 11 | A Playwright journey searches, filters by BPM range, opens a track, sees More like this, likes it, adds it to a playlist, follows its uploader and sees that uploader's next upload in the feed. | | | claude-sonnet-5-5 · medium | [#33](https://github.com/Gemmon/Watify/issues/33) |
| 34 | Web account, safety and admin screens | plan.md § 11 | Playwright tests cover changing the password, reporting a comment, an admin removing it from the moderation queue, blocking a user, and deleting an account from settings and from the public deletion page. | | | claude-sonnet-5-5 · medium | [#34](https://github.com/Gemmon/Watify/issues/34) |
| 35 | Android skeleton, API client and sign-in | plan.md § 12 | `./gradlew lint testDebugUnitTest assembleDebug` passes in CI, the client is generated from `backend/openapi.json`, and on an emulator a user registers and logs in with email and with Google, tokens stored encrypted. | | #17 | claude-sonnet-5-5 · high | [#35](https://github.com/Gemmon/Watify/issues/35) |
| 36 | Android playback service with Media3 | plan.md § 12 | On an emulator, playback continues for 10 minutes with the screen off and the app in the background, notification and lock-screen controls work, headphone disconnect pauses, and the Maestro flow `playback.yaml` passes. | | | claude-opus-5-5 · high | [#36](https://github.com/Gemmon/Watify/issues/36) |
| 37 | Android upload from device | plan.md § 12 | A Maestro or instrumented test picks a fixture audio file on the emulator, uploads it in the background with a progress notification until the track is ready, and a killed upload is retried. | | | claude-sonnet-5-5 · high | [#37](https://github.com/Gemmon/Watify/issues/37) |
| 38 | Android discovery, library and safety screens | plan.md § 12 | A Maestro journey searches, filters by BPM, opens a track, sees More like this, likes it, adds it to a playlist, follows the uploader, reports and blocks a user and deletes the account in-app, on an emulator. | | | claude-sonnet-5-5 · medium | [#38](https://github.com/Gemmon/Watify/issues/38) |
| 39 | Google Play Console app and internal testing track | plan.md § 12 | The owner confirms the Play Console app exists with the Data safety form, the UGC declaration, the `mediaPlayback` (playback) and `dataSync` (uploads) foreground-service declarations, privacy-policy and account-deletion URLs completed, and the team added as internal testers. | owner and Google | #28 | owner | [#39](https://github.com/Gemmon/Watify/issues/39) |
| 40 | Test strategy and CI test layers | plan.md § 13 | pytest is split into `tests/unit` and `tests/integration` (integration needs `TEST_DATABASE_URL` and always runs in CI), CI reports coverage with an 80% gate on `watify/domain`, and `docs/testing/strategy.md` matches the layers in `.github/workflows/ci.yml`. | | | claude-sonnet-5-5 · medium | [#40](https://github.com/Gemmon/Watify/issues/40) |
| 41 | API contract tests | plan.md § 13 | A CI job runs Schemathesis against the API container from `backend/openapi.json` with zero 5xx responses, and the oasdiff check fails a test PR that removes a response field. | | | claude-sonnet-5-5 · medium | [#41](https://github.com/Gemmon/Watify/issues/41) |
| 42 | Web E2E suite in CI | plan.md § 13 | The Playwright suite runs in CI against the API and web started in the job (Postgres service container), on main and nightly, uploads traces on failure, and passes. | | | claude-sonnet-5-5 · medium | [#42](https://github.com/Gemmon/Watify/issues/42) |
| 43 | Android E2E with Maestro | plan.md § 13 | A `workflow_dispatch` run boots an emulator on a Linux runner, installs the debug build against the API started in the job and passes all Maestro flows. | | | claude-sonnet-5-5 · medium | [#43](https://github.com/Gemmon/Watify/issues/43) |
| 44 | Load test with k6 | plan.md § 13 | A manual workflow runs k6 against the API started in the job with the browse, search, stream-URL and upload scenarios and p95 thresholds, and the results are recorded in `docs/testing/load-results.md`. | | | claude-sonnet-5-5 · low | [#44](https://github.com/Gemmon/Watify/issues/44) |
| 45 | Pull-request CI pipeline | plan.md § 14 | A PR touching only `web/` runs only web jobs plus ci-gate, a PR touching `backend/` runs backend jobs, ci-gate is green only when every triggered job passes, the openapi drift check fails on a stale `openapi.json`, and measured minutes per run are recorded in `docs/operations/ci-minutes.md`. | | | claude-sonnet-5-5 · medium | [#45](https://github.com/Gemmon/Watify/issues/45) |
| 46 | Security scanning | plan.md § 14 | Dependabot opens update PRs for uv, npm, gradle, docker and actions, Semgrep, Trivy and gitleaks run on PRs, and a test branch with a fake key is flagged by gitleaks. | | | claude-haiku-5-5 · medium | [#46](https://github.com/Gemmon/Watify/issues/46) |
| 47 | Continuous deployment to the free tier | plan.md § 14 | Merging to main deploys API, worker and web, runs migrations once, and `/api/healthz` on the Pages domain reports the merged commit SHA; redeploying the previous SHA rolls back. | | #49 | claude-opus-5-5 · high | [#47](https://github.com/Gemmon/Watify/issues/47) |
| 48 | Android release pipeline | plan.md § 14 | Pushing the tag `android-v0.1.0` builds a signed AAB in CI and it appears in the Play internal testing track. | | #39 | claude-sonnet-5-5 · medium | [#48](https://github.com/Gemmon/Watify/issues/48) |
| 49 | External accounts and secrets | plan.md § 15 | The owner confirms in the issue that the Cloudflare, Neon, Fly.io, Sentry, email-provider and AcoustID accounts listed in the body exist and each named secret is set as a GitHub repository secret (D-031). | owner | | owner | [#49](https://github.com/Gemmon/Watify/issues/49) |
| 50 | Observability and free-tier budget check | plan.md § 15 | A test error from API, worker, web and Android each shows in Sentry with release set to the commit SHA, and the weekly budget workflow prints Neon storage and compute-hours, R2 storage and Fly usage with warnings at the D-006 thresholds. | | #49 | claude-sonnet-5-5 · medium | [#50](https://github.com/Gemmon/Watify/issues/50) |
| 51 | Nightly backups and restore drill | plan.md § 15 | The nightly workflow stores an age-encrypted pg_dump in R2 `backups/` with 14-day retention, and the documented restore of the latest dump into a fresh Neon branch succeeds with matching row counts. | | #49 | claude-sonnet-5-5 · medium | [#51](https://github.com/Gemmon/Watify/issues/51) |
| 52 | VPS migration runbook and dry run | plan.md § 15 | `docs/operations/vps-migration.md` covers provisioning, `infra/compose.prod.yaml` with Caddy, the data move, the proxy switch and rollback, and a dry run with a restored backup on a local VM or compose passes the smoke test. | | | claude-sonnet-5-5 · high | [#52](https://github.com/Gemmon/Watify/issues/52) |
| 53 | Closed beta launch decision | plan.md § 15 | The owner ticks every item of the launch checklist in the issue and confirms the first beta users are invited. | owner | #28, #29, #49 | owner | [#53](https://github.com/Gemmon/Watify/issues/53) |
| 57 | Spike, account part: Neon, Fly, R2, Pages | plan.md § 1 | `docs/spikes/001-free-tier.md` records assumptions 2, 3, 4 and 6, and the real-machine part of assumption 1, as confirmed or refuted, each with the command or page used and measured numbers; every refuted one has a new row in `docs/decisions-log.md`, and the worker machine size is written down for #47. | | #49 | claude-opus-5-5 · high | [#57](https://github.com/Gemmon/Watify/issues/57) |

## Issue bodies

Each body below is published as written, between its markers.

<!-- issue:1 -->
### 1. Monorepo skeleton and conventions

Source: plan.md § 1
Done when: The repo has `backend/`, `web/`, `android/`, `infra/` each with a README, plus `.editorconfig`, `.gitignore` and `.env.example`, and `pre-commit run --all-files` passes on a clean clone.
Worker: claude-sonnet-5-5 · medium

**What to change**
- Create the layout from D-012: `backend/` (uv project, package `watify`, `Dockerfile.api`, `Dockerfile.worker`), `web/` (pnpm, Vite React TS template), `android/` (Gradle wrapper, version catalog, empty app module), `infra/`, `.github/workflows/` (empty for now).
- `.editorconfig`, `.gitignore` (keep the existing `.claude/skills`, `loop/` and `.env` lines), `.env.example` listing every variable the plan names, with placeholder values only.
- `.pre-commit-config.yaml`: ruff (lint + format), prettier, eslint, ktlint, gitleaks, end-of-file-fixer, trailing-whitespace.
- Root `README.md`: what Watify is, prerequisites (Docker Desktop, uv, pnpm, JDK 21, Android Studio), quickstart pointing at `docker compose up --build --wait`.

**Implementation recommendation**
- Pin tool versions: `.python-version` (3.14, see D-013 and the spike), `web/package.json` `packageManager` field, Gradle version catalog.
- Keep generated clients out of the tree until #4 and #30 generate them.

**Decisions:** D-012, D-013, D-030
<!-- /issue -->

<!-- issue:2 -->
### 2. Local development without Docker

Source: plan.md § 1
Done when: Following `docs/operations/local-dev.md` on a clean clone, a developer gets a personal Neon branch, `uv run --env-file ../.env.local uvicorn --factory watify.api:create_app` answers `/readyz` with 200, and a verification email from the console mailer shows its link in the API log.
Depends on: #1, #4
Worker: claude-sonnet-5-5 · medium

**What to change** (D-031: no Docker on developer machines; replaces the compose dev stack)
- `docs/operations/local-dev.md`: a personal Neon branch per developer (`neon checkout dev-<name> --create`, `neon env pull` into `.env.local`, git-ignored), `TEST_DATABASE_URL` for database tests, running the API with `uv run --env-file`, the web with `corepack pnpm dev` and its `/api` proxy, the worker with `WORKER_EXIT_WHEN_IDLE_SECONDS` unset.
- A console mail sender (`MAIL_BACKEND=console`) that logs each email with its links, for local runs and tests; SMTP stays the production sender.
- Vite dev proxy: `/api` to `http://localhost:8000` without the prefix, matching the Pages Function.
- Object storage for local runs: a dev prefix in the R2 bucket once #8 lands (S3 API only, D-006).

**Implementation recommendation**
- Dev branches expire (neon.ts sets a 7-day TTL for new branches); document recreating one.
- On Windows without `--reload`, uvicorn needs `--loop asyncio:SelectorEventLoop` (psycopg async).

**Decisions:** D-006, D-016, D-031
<!-- /issue -->

<!-- issue:3 -->
### 3. Spike, local part: essentia, Procrastinate, GitHub limits

Source: plan.md § 1
Done when: `docs/spikes/001-free-tier.md` records assumptions 1, 5, 7 and 8 below as confirmed or refuted, each with the command or page used and measured numbers, and every refuted one has a new row in `docs/decisions-log.md`.
Worker: claude-opus-5-5 · high

The checks that need no Fly or Cloudflare account. The rest (Neon resume time, Fly, R2, Pages) are in #57, which is blocked by #49.

**Assumptions to check (research marked them unconfirmed or risky)**
1. `essentia-tensorflow` installs on `python:3.14-slim` x86_64 (else the newest CPython it ships wheels for, D-013); Discogs-EffNet, Genre Discogs400 and TempoCNN models load; CPU time and peak RAM for a 4-minute track in a throwaway GitHub Actions job with `docker run --cpus=1 --memory=1g` and `--cpus=2 --memory=2g` (stand-ins for Fly shared-cpu-1x 1 GB and shared-cpu-2x 2 GB; #57 confirms on real machines).
5. Procrastinate: licence, recent releases, and against Postgres 18 (CI service container or a Neon dev branch): enqueue, retry with backoff, and the worker exiting when idle. If any fails, use the own SKIP LOCKED table (D-015).
7. Branch protection and required checks on a private repository under GitHub Free (check on Gemmon/Watify with `gh api`).
8. Actions minutes for the backend and web CI jobs that exist (`.github/workflows/ci.yml`), plus an estimate for Android.

Already confirmed on 2026-12-03 while linking Neon (record it in the write-up): Neon project in `eu-central-1` runs PostgreSQL 18.7 with `vector` 0.8.7, `pg_trgm`, `unaccent` and `citext` available.

**Implementation recommendation**
- Throwaway code lives in `spikes/` and is deleted after the write-up; only the write-up and decision rows stay.
- If assumption 1 lands on a Python other than 3.14, update `backend/.python-version` and the Dockerfiles in the same PR.

**Decisions:** D-005, D-013, D-015, D-027, D-031
<!-- /issue -->

<!-- issue:4 -->
### 4. FastAPI application skeleton

Source: plan.md § 2
Done when: `uv run pytest` in `backend/` passes with tests for `/healthz`, `/readyz` and the problem+json error format, and `uv run python -m watify.export_openapi` writes `backend/openapi.json`.
Depends on: #1
Worker: claude-sonnet-5-5 · medium

**What to change**
- App factory `watify.api.create_app()`, routers per domain (empty stubs), pydantic-settings `Settings` read only from env, structlog JSON logging with request id middleware, RFC 9457 problem+json exception handlers, Sentry init behind `SENTRY_DSN`.
- `/healthz` (no dependencies) and `/readyz` (database `SELECT 1`), `X-Release` header from `RELEASE_SHA`.
- `watify.export_openapi` module writing a stable, sorted `backend/openapi.json`.
- `Dockerfile.api`: multi-stage, uv sync in a builder, slim runtime, non-root user.

**Implementation recommendation**
- SQLAlchemy 2 async engine with psycopg 3; one session per request via dependency.
- Keyset pagination helper and a shared `Page[T]` response model now, so every list endpoint uses it.

**Decisions:** D-002, D-013, D-028
<!-- /issue -->

<!-- issue:5 -->
### 5. Postgres job queue and on-demand worker

Source: plan.md § 2
Done when: An integration test enqueues a job through `enqueue_and_wake()`, the woken worker runs it exactly once, a failing job is retried with backoff and ends `failed` after the limit, and the worker exits after `WORKER_EXIT_WHEN_IDLE_SECONDS`.
Depends on: #3, #4, #6
Worker: claude-opus-5-5 · high

**What to change**
- Queue on Postgres: Procrastinate if the spike (#3) confirms it, otherwise an own `jobs` table (`id, kind, payload JSONB, status, attempts, run_after, locked_by, locked_at, last_error`) consumed with `SELECT ... FOR UPDATE SKIP LOCKED`.
- Worker process `python -m watify.worker`: a tiny HTTP server with `POST /wake` (returns 202, starts draining if idle) and `GET /healthz`; drains jobs; exits after `WORKER_EXIT_WHEN_IDLE_SECONDS` of no work when the variable is set.
- Shutdown without lost wakes: when the idle limit is reached the worker stops accepting wakes (`/wake` answers 503), checks the queue once more, and exits only if it is empty.
- `enqueue_and_wake(kind, payload)` in the API: inserts the job in the caller's transaction; after commit fires `POST {WORKER_WAKE_URL}/wake` with a short timeout and retries up to 3 times with backoff on 503 or a connection error (Fly autostart then starts a fresh machine); after that the job waits for the next wake or cron.
- On Fly the worker app runs with `auto_stop_machines = "off"` and `auto_start_machines = true`: it stops only because the process exits, never in the middle of a job (#47).
- `POST /internal/cron` (shared secret header) enqueues periodic jobs and wakes the worker.

**Implementation recommendation**
- Task registry with explicit idempotency keys; exponential backoff with jitter; max attempts per kind; `failed` jobs visible to admins with a retry action.
- Recover jobs locked by a worker that died (lock timeout).

**Decisions:** D-006, D-015
<!-- /issue -->

<!-- issue:6 -->
### 6. Database schema v1 and Alembic baseline

Source: plan.md § 3
Done when: Against the `pgvector/pgvector` image, `alembic upgrade head`, `alembic downgrade base` and `alembic upgrade head` all succeed in CI, and `docs/architecture/data-model.md` lists the same tables.
Depends on: #4
Worker: claude-opus-5-5 · high

**What to change**
- Alembic setup in `backend/`, baseline migration creating extensions (`vector`, `pg_trgm`, `unaccent`, `citext`) and the v1 tables from plan.md § 3: accounts, tracks, track files, analysis, embeddings (`halfvec(n)` with HNSW, n from the Discogs-EffNet model), overrides, social, behaviour, moderation, queue.
- `tracks.search_document` tsvector (`simple` config through an immutable unaccent wrapper) over title, uploader display name, tags and effective genre/style, with a GIN index. Not a GENERATED column (it cannot read `users` or the analysis and override tables): one SQL function `refresh_search_document(track_ids)` that write paths call, plus a reindex task for display-name changes and analyzer switches (D-020). Trigram GIN indexes on track title and user display name.
- SHA-256 and the Chromaprint fingerprint live on the original's `track_files` row, not in `track_analysis` (D-019).
- Foreign keys with explicit `ON DELETE` behaviour that supports account deletion (#16) and anonymised listen events.
- Update `docs/architecture/data-model.md` to the exact tables and columns.

**Implementation recommendation**
- Status columns as Postgres enums or check constraints; timestamps `timestamptz` with defaults; UUIDv7 primary keys for public ids.
- A CI test that runs upgrade, downgrade, upgrade on a fresh container.

**Decisions:** D-014, D-020, D-021
<!-- /issue -->

<!-- issue:7 -->
### 7. Seed data and audio test fixtures

Source: plan.md § 3
Done when: `uv run python -m watify.seed` (against a Neon dev branch locally, and the Postgres service in CI) creates the documented users and tracks, the fixture generator produces click tracks at 90, 120, 128 and 174 BPM, and every non-generated fixture has an entry in `backend/tests/fixtures/LICENSES.md`.
Depends on: #2, #6
Worker: claude-sonnet-5-5 · low

**What to change**
- `backend/tests/fixtures/generate.py`: ffmpeg-based (ffmpeg on PATH locally, installed in the CI job) click tracks at known BPMs, sine and noise clips, a long and an over-limit file for rejection tests, a re-encoded MP3 copy for duplicate tests.
- A small set of CC0 music tracks (one per a few top-level genres) with source URL, licence and expected genre in `LICENSES.md`.
- `watify.seed`: users (admin, two uploaders, listeners), tracks with analysis rows (fake vectors allowed), likes, follows, playlists, listen events; a `--tracks 10000` option for benchmarks (#22, #24).

**Decisions:** D-026
<!-- /issue -->

<!-- issue:8 -->
### 8. Object storage adapter and bucket configuration

Source: plan.md § 4
Done when: An integration test against SeaweedFS (a service container in CI) uploads through a presigned PUT and reads back through a presigned GET with a Range header that returns HTTP 206, and `infra/r2-cors.json` and `infra/r2-lifecycle.json` exist.
Depends on: #4
Worker: claude-sonnet-5-5 · medium

**What to change**
- `watify.storage` adapter over boto3 S3: `presign_put(key, content_type, expires)`, `presign_get(key, expires)`, `head(key)`, `delete(key)`, `delete_prefix(prefix)`; endpoint, region, bucket and credentials from env only.
- Key layout from plan.md § 4.
- `infra/r2-cors.json` (PUT and GET from the Pages origin and localhost) and `infra/r2-lifecycle.json` (abort incomplete uploads after 1 day, expire `backups/` after 14 days), with the `wrangler` or S3 commands to apply them in the infra README.

**Implementation recommendation**
- Path-style addressing for SeaweedFS, virtual-host style for R2; both through config.
- Never log presigned URLs.

**Decisions:** D-016, D-017
<!-- /issue -->

<!-- issue:9 -->
### 9. Upload API and track state machine

Source: plan.md § 4
Done when: API tests cover draft to uploaded to processing to ready to published, the rejected paths (over 200 MB, not audio, expired upload URL) and the per-user daily quota.
Depends on: #5, #6, #8, #14
Worker: claude-opus-5-5 · high

**What to change**
- `POST /tracks` (title, description, tags, visibility; terms accepted required) creates a draft and returns a presigned PUT for the original and optionally for a cover.
- `POST /tracks/{id}/complete`: HEAD the object, reject over 200 MB, set `uploaded`, `enqueue_and_wake("process_track")`.
- One state machine module owning every transition: `draft, uploaded, processing, ready, published, rejected, failed, held_for_review, removed`; illegal transitions raise.
- `watify.visibility`: one query filter for every track read: the owner always; others only when published and the visibility allows the caller. #26 adds blocks and removals to the same helper, so every read path picks them up.
- `GET /tracks/{id}` exposes status and, when ready, analysis and media URLs; `POST /tracks/{id}/publish`; per-user daily upload quota (configurable, default 20).

**Implementation recommendation**
- Drafts never completed are cleaned by a periodic job after 24 h, together with their objects.
- Idempotent `complete` (a retry after success returns the same state).

**Decisions:** D-015, D-017, D-029
<!-- /issue -->

<!-- issue:10 -->
### 10. Transcoding, loudness, peaks and stream endpoint

Source: plan.md § 4
Done when: A worker test turns a fixture WAV into an `.m4a` that ffprobe reports as AAC-LC near 160 kbps with integrated loudness -14 ± 1 LUFS and a 1,000-value peaks JSON, and `GET /tracks/{id}/stream` returns JSON with a presigned URL that serves the file with Range support, and refuses a private track to anyone but its owner.
Depends on: #7, #9
Worker: claude-opus-5-5 · medium

**What to change**
- `process_track` task part 1: download original to a temp dir, ffprobe validation (has an audio stream, duration ≤ 20 min, else `rejected` with reason), two-pass `loudnorm` to -14 LUFS / -1 dBTP, encode AAC-LC 160 kbps 48 kHz stereo `.m4a` with `-movflags +faststart`, peaks JSON (1,000 max-abs bins via numpy), cover to WebP 512 and 256 with Pillow, upload outputs, record `track_files`, then hand over to analysis (#11).
- `GET /tracks/{id}/stream` returns `{url, expires_at}` with a 1-hour presigned GET of the stream file, authorised through the visibility helper (#9; blocks join it with #26). No redirect: an `<audio>` element cannot send the bearer token, and the Pages proxy must never pull audio (D-023).
- Schedule deletion of the original 7 days after success.

**Implementation recommendation**
- `Dockerfile.worker` installs ffmpeg from Debian packages; keep the image x86_64.
- Bound memory: stream decode through ffmpeg pipes, not whole-file numpy arrays, for long tracks.

**Decisions:** D-016, D-018
<!-- /issue -->

<!-- issue:11 -->
### 11. Analyzer interface and Essentia analyzer

Source: plan.md § 5
Done when: On the fixtures the analyzer reports BPM within ± 2 of each click track (or exactly half or double with the octave flag set), each CC0 genre fixture gets the top-level genre recorded for it in `LICENSES.md`, and every stored analysis row carries analyzer, model_id and model_version.
Depends on: #3, #5, #6, #7, #10
Worker: claude-opus-5-5 · high

**What to change**
- `Analyzer` protocol (`name`, `model_id`, `model_version`, `analyze(path) -> AnalysisResult`) and a registry selected by `ACTIVE_ANALYZER_VERSION`.
- `EssentiaAnalyzer`: decode to 16 kHz mono; BPM from RhythmExtractor2013 and TempoCNN, combined with a confidence and a half/double-time flag; key and scale; loudness; Discogs-EffNet embedding averaged over patches; Genre Discogs400 head to top-3 styles with scores and the top-level genre (15 headings).
- Analyse bounded windows for long tracks (for example 3 × 30 s spread over the track) to cap CPU; record timing per track.
- `process_track` part 2 stores `track_analysis` and the embedding row, then moves the track to `ready`.

**Implementation recommendation**
- Download model files at image build time with pinned SHA-256 checksums into `/models`.
- Non-commercial only (CC BY-NC-SA weights, AGPL code): keep every Essentia import inside the analyzer module so a permissive analyzer can replace it (D-005).

**Decisions:** D-005, D-013, D-014
<!-- /issue -->

<!-- issue:12 -->
### 12. Duplicate and known-recording detection

Source: plan.md § 5
Done when: Uploading a fixture twice, and a re-encoded MP3 copy of it, puts the second and third uploads in `held_for_review` with the matched track id, a different fixture passes, and the AcoustID lookup is skipped cleanly when no key is set.
Depends on: #7, #11
Worker: claude-sonnet-5-5 · high

**What to change**
- SHA-256 of the original; Chromaprint fingerprint via `fpcalc -raw` (bundle fpcalc 1.6.x in the worker image); both stored on the original's `track_files` row so re-analysis never recomputes or duplicates them (D-019).
- Candidate search: tracks with duration within ± 3 s and embedding distance below a threshold (pgvector), then compare fingerprints by bit-error rate over the best offset; above the threshold the new track goes `held_for_review` with `matched_track_id`.
- AcoustID lookup (`ACOUSTID_API_KEY`, max 3 requests/s) flags matches with known released recordings for review, storing the matched recording metadata as evidence.

**Implementation recommendation**
- Make thresholds config values and log the scores, so moderators can tune them.
- AcoustID is free only for non-commercial use (D-019): keep it behind a feature flag.

**Decisions:** D-019, D-029
<!-- /issue -->

<!-- issue:13 -->
### 13. Re-analysis and model-version backfill

Source: plan.md § 5
Done when: A test runs the backfill with a fake analyzer v2 over seeded tracks, v1 and v2 rows coexist, and switching `ACTIVE_ANALYZER_VERSION` makes the shared analysis read helper and browse (#23) return v2; search and recommendations use the same helper when they land.
Depends on: #11, #23
Worker: claude-sonnet-5-5 · medium

**What to change**
- Admin-triggered `backfill_analysis(version, batch_size)` task that re-analyses tracks from their stream files in batches, resumable and idempotent.
- Reads (search, browse, recommendations) go through one query helper that picks the active version.
- A migration pattern for a new embedding dimension (new table or column plus its HNSW index).

**Decisions:** D-005, D-014, D-021
<!-- /issue -->

<!-- issue:14 -->
### 14. Email and password accounts

Source: plan.md § 6
Done when: API tests cover register with terms acceptance (stored per user and terms version), email verification via a link captured from the console mailer, login, refresh rotation, refresh reuse revoking the token family, logout, password reset, and HTTP 429 from the rate limits.
Depends on: #6
Worker: claude-opus-5-5 · high

**What to change**
- `POST /auth/register`, `/auth/verify`, `/auth/login`, `/auth/refresh`, `/auth/logout`, `/auth/password/forgot`, `/auth/password/reset`.
- argon2id hashing (pwdlib), access JWT 15 min (HS256 with `kid`, keys from env), refresh tokens 30 days stored hashed with a family id, rotated on use, reuse revokes the family.
- Web: refresh token in an HttpOnly, Secure, SameSite=Strict cookie scoped to `/api/auth`. Android (header `X-Client: android`): the API reads the refresh token only from the JSON body and ignores any cookie; a request that carries the refresh cookie never gets a token in the body, so page scripts can never read one.
- Terms core (moved here from #27): `terms_versions` seeded with a placeholder version, acceptance stored per user and version at registration, and a `require_current_terms` dependency that posting endpoints use (#9, #21); #27 adds the texts and the re-acceptance flow.
- Rate-limit keys use the client IP: trust `X-Client-IP` only when `X-Proxy-Secret` matches `PROXY_SHARED_SECRET` (constant-time compare), else the socket peer; extend `web/functions/api/[[path]].ts` to send both from `CF-Connecting-IP`.
- Mailer interface with an SMTP sender (provider from env) and a console sender for local runs and tests (#2), plain-text and HTML templates.

**Implementation recommendation**
- Same response for unknown email and wrong password; constant-time comparisons; rate limits per IP and per email.
- Email tokens single-use and hashed in the database.

**Decisions:** D-010, D-022, D-023, D-029
<!-- /issue -->

<!-- issue:15 -->
### 15. Sign in with Google on web and Android

Source: plan.md § 6
Done when: Tests with a mocked Google JWKS accept valid ID tokens for the web and Android client ids and reject wrong audience, expired and unverified-email tokens, a verified Google email links to an existing account only when that account's email is verified and otherwise takes the account over (password cleared, all sessions revoked), and a real Google login works on the deployed site.
Blocked by: #17
Depends on: #14, #47
Worker: claude-opus-5-5 · high

**What to change**
- Web: `GET /auth/google/start` (authorization code + PKCE; state, nonce and verifier in a short-lived signed cookie with `SameSite=Lax`, HttpOnly, Secure, `Path=/api/auth/google`: a Strict cookie would not come back on Google's cross-site redirect) and `GET /auth/google/callback` (exchange, verify ID token, sign in, set refresh cookie, redirect to the app) with Authlib.
- Android: `POST /auth/google/token` accepting a Credential Manager ID token, verified with google-auth against both client ids.
- `auth_identities` rows; Google must report the email as verified. Link to an existing account only when that account's email is already verified; if it is not, Google sign-in takes the account over: clear the password, revoke every refresh-token family, mark the email verified (stops pre-registration takeover). First Google sign-in requires terms acceptance before posting.

**Decisions:** D-010, D-022
<!-- /issue -->

<!-- issue:16 -->
### 16. Profile, account deletion and data export

Source: plan.md § 6
Done when: An API test deletes a user who has tracks, comments, likes, playlists and follows, after which no row references the user except anonymised listen events and their storage objects are gone, and `GET /me/export` returns their data as JSON.
Depends on: #9, #14, #18, #19, #20, #21
Worker: claude-sonnet-5-5 · high

**What to change**
- `GET/PATCH /me` (display name, avatar via presigned PUT, bio), change email (re-verify), change password.
- `DELETE /me` (password or recent re-auth required): marks the account deleted, revokes tokens, enqueues `delete_account` which removes content rows and storage prefixes and anonymises listen events; idempotent. If the user had an upheld copyright strike or a ban, keep a `banned_identities` row (SHA-256 of the normalised email, reason, strike count) so registration and Google sign-in refuse the same email (D-029).
- `GET /me/export`: JSON of profile, tracks metadata, likes, playlists, follows, comments.
- Public page route data for the web deletion page (D-029, Google Play requirement).

**Decisions:** D-029
<!-- /issue -->

<!-- issue:17 -->
### 17. Google OAuth consent screen and client ids

Source: plan.md § 6
Done when: The owner confirms in the issue that the Google Cloud consent screen is configured and web and Android OAuth client ids exist (Android with debug and upload-key SHA-1), stored as the named GitHub secrets.
Waits on: owner
Worker: owner

**Owner steps**
- Google Cloud project `watify`; OAuth consent screen (external, app name, support email, scopes `openid email profile`, test users while in testing).
- OAuth client ids: Web (redirect URI `https://<pages-domain>/api/auth/google/callback` and `http://localhost:5173/api/auth/google/callback`), Android (package name, SHA-1 of the debug keystore and of the upload key).
- Store as GitHub repository secrets (D-031): `GOOGLE_WEB_CLIENT_ID`, `GOOGLE_WEB_CLIENT_SECRET`, `GOOGLE_ANDROID_CLIENT_ID`. Write only the names in the issue.

**Decisions:** D-010
<!-- /issue -->

<!-- issue:18 -->
### 18. Likes and listen events

Source: plan.md § 7
Done when: API tests cover like, unlike and list, batched start and end listen events with idempotency keys where a resent batch is not counted twice, play counts that count only listens of 30 seconds or more, and the roll-up of events older than 180 days.
Depends on: #9, #14
Worker: claude-sonnet-5-5 · medium

**What to change**
- `PUT/DELETE /tracks/{id}/like`, `GET /me/likes`.
- `POST /listens` batch: `client_event_id`, track, event (`start` or `end`), on `end` `listened_ms` and `reason` (`complete`, `skip`, `stop`, `close`), position_ms, source (`search`, `playlist`, `recs:<shelf>`, `feed`, `track`), occurred_at. No periodic progress events.
- Nightly: a `start` with no `end` after 24 h is closed with `reason = close`; raw events older than 180 days roll up into a daily per-user-per-track table and are deleted (keeps Neon storage bounded).
- `track_stats` job aggregating plays (≥ 30 s listened) and likes.

**Decisions:** D-021
<!-- /issue -->

<!-- issue:19 -->
### 19. Playlists

Source: plan.md § 7
Done when: API tests cover create, rename, delete, add, remove, reorder with contiguous positions, public and private visibility, and blocked users not seeing each other's playlists.
Depends on: #14, #26
Worker: claude-sonnet-5-5 · medium

**What to change**
- CRUD under `/playlists`, `POST /playlists/{id}/tracks`, `DELETE /playlists/{id}/tracks/{position}`, `POST /playlists/{id}/reorder` (from, to) keeping positions contiguous in one transaction.
- Visibility public or private; reports apply to public playlists (#26).

**Decisions:** D-009, D-029
<!-- /issue -->

<!-- issue:20 -->
### 20. Follows and new-uploads feed

Source: plan.md § 7
Done when: API tests cover follow, unfollow, follower and following lists, and a feed of followed users' newly published tracks, newest first, with keyset pagination.
Depends on: #9, #14, #26
Worker: claude-sonnet-5-5 · medium

**What to change**
- `PUT/DELETE /users/{id}/follow`, `GET /users/{id}/followers`, `GET /users/{id}/following`, `GET /me/feed`.
- Feed query on `published_at` with keyset pagination; excludes blocked users.

**Decisions:** D-009
<!-- /issue -->

<!-- issue:21 -->
### 21. Comments

Source: plan.md § 7
Done when: API tests cover posting after terms acceptance, one level of replies, editing and deleting own comments, track owners deleting comments on their tracks, word-filter rejection, rate limiting and hiding comments of blocked users.
Depends on: #14, #26
Worker: claude-sonnet-5-5 · medium

**What to change**
- `GET/POST /tracks/{id}/comments`, `PATCH/DELETE /comments/{id}`, replies with `parent_id` (one level).
- Word filter (configurable list) and per-user rate limit; reported comments enter the moderation queue (#26).

**Decisions:** D-009, D-029
<!-- /issue -->

<!-- issue:22 -->
### 22. Search with typo tolerance and filters

Source: plan.md § 8
Done when: On seeded data, tests find tracks by title, artist and tag, find `techno` tracks for the query `tehcno`, filter exactly by genre and BPM range, never return blocked users' or removed tracks, and a benchmark over 10,000 seeded tracks shows p95 under 200 ms.
Depends on: #7, #11, #26
Worker: claude-sonnet-5-5 · high

**What to change**
- `GET /search` with `q`, `genre`, `style`, `bpm_min`, `bpm_max`, `key`, `sort` (relevance, new, popular), cursor.
- Ranking: `ts_rank` on the tsvector unioned with trigram similarity on title and artist for typo matches, deduplicated and merged; filters on effective genre and BPM (override if present, else active analysis).
- Users search (display name, trigram) as a separate section of the response.
- Benchmark script using the 10,000-track seed (#7) and `EXPLAIN ANALYZE` notes in the PR.

**Decisions:** D-020
<!-- /issue -->

<!-- issue:23 -->
### 23. Genre and BPM browse with uploader corrections

Source: plan.md § 8
Done when: `GET /genres` returns the 15 top-level genres with styles and counts matching seed data, `GET /tracks` filters by genre and BPM range, and an uploader override of genre or BPM (including double and half) is shown instead of the analysis.
Depends on: #11
Worker: claude-sonnet-5-5 · medium

**What to change**
- `GET /genres` (tree with counts, cached), `GET /tracks?genre=&style=&bpm_min=&bpm_max=&sort=new|popular`, BPM bucket counts for the browse page.
- `PUT /tracks/{id}/overrides` (owner only): genre, style, BPM, or a double/half action; stored in `track_overrides` and kept as labelled data.

**Decisions:** D-005, D-020
<!-- /issue -->

<!-- issue:24 -->
### 24. More like this

Source: plan.md § 9
Done when: On seed data, similar-track results are the embedding nearest neighbours after MMR re-ranking, never include unpublished or blocked content or the caller own tracks, hold at most 2 tracks per uploader in the top 10, and p95 is under 100 ms for 10,000 tracks.
Depends on: #11, #26
Worker: claude-opus-5-5 · high

**What to change**
- `GET /tracks/{id}/similar`: HNSW kNN (cosine) on the active model's embeddings with an over-fetch, filter, then MMR re-ranking (lambda configurable) and a per-uploader cap.
- `hnsw.ef_search` tuned for recall at the latency budget; numbers recorded in the PR.

**Decisions:** D-014, D-021
<!-- /issue -->

<!-- issue:25 -->
### 25. For you, taste profile and offline evaluation

Source: plan.md § 9
Done when: The offline evaluation script on synthetic listening sessions reports hit-rate@10 above the popularity baseline, a new user with onboarding genres gets 20 recommendations, and impressions and clicks are logged.
Depends on: #18, #20, #24
Worker: claude-opus-5-5 · high

**What to change**
- Onboarding: `PUT /me/onboarding-genres` (3+ genres).
- `refresh_taste(user)` task: recency-weighted mean of embeddings of liked (3), completed (1) and skipped (-0.5) tracks, stored in `user_taste`; triggered after event batches and nightly via `/internal/cron`.
- `GET /me/recommendations?shelf=for_you|because_you_listened|popular_in_genres`: candidate generation (taste neighbours, followed uploads, popular in onboarding genres), exclusion of recent plays and blocked users, blend and MMR diversity.
- `rec_impressions` logging (shelf, position, track) and click attribution through listen `source`.
- `python -m watify.recs.evaluate`: hit-rate@10 on held-out synthetic sessions versus popularity, run in CI on seed data.

**Decisions:** D-021
<!-- /issue -->

<!-- issue:26 -->
### 26. Reporting, blocking and moderation queue

Source: plan.md § 10
Done when: API tests cover reports on tracks, comments, playlists and users, admin remove and restore of tracks, comments and playlists, clearing a profile's bio and avatar, strike recording and the third upheld copyright strike banning uploads, `python -m watify.admin promote`, and the visibility helper hiding blocked users and removed content both ways; held-for-review tracks appear in the queue. Each read path (#19 to #25) tests its own filtering.
Depends on: #9, #14
Worker: claude-sonnet-5-5 · high

**What to change**
- `POST /reports` (target type track, comment, user, playlist; reason: copyright, abuse, spam, other; details), `PUT/DELETE /users/{id}/block`.
- Admin role; `GET /admin/moderation` (reports and held tracks), `POST /admin/moderation/{id}/actions` (remove, restore, warn, ban, uphold copyright strike), `audit_log` for every action.
- Strikes: 3 upheld copyright strikes set `upload_banned`; strikes and bans survive account deletion through `banned_identities` (#16).
- Playlists: `removed_at`, `removed_by`, admin remove and restore. Profiles: admin clears bio and avatar (`profile_cleared_at`), logged in `audit_log`.
- First admin: `python -m watify.admin promote <email>` (logged); no endpoint grants the role.
- Extend the visibility helper from #9 with blocks (both ways) and removals, so every read path applies them.

**Decisions:** D-019, D-029
<!-- /issue -->

<!-- issue:27 -->
### 27. Draft legal texts and terms versioning

Source: plan.md § 10
Done when: Drafts of the terms of use, privacy policy and copyright and takedown policy exist in `docs/legal/`, `GET /legal/{doc}` serves the current version, and a test shows a new terms version blocks posting until the user accepts it.
Depends on: #14
Worker: claude-sonnet-5-5 · medium

**What to change**
- Drafts in `docs/legal/`: terms of use (uploader warrants rights, prohibited content, non-commercial service, termination), privacy policy (data collected, purposes, retention, deletion and export, processors: Cloudflare, Neon, Fly.io, Sentry, email provider, AcoustID, Google (sign-in), GitHub (CI runs the database backups); account deletion keeps listen events only after irreversible anonymisation), copyright and takedown policy (notice contents, counter-notice, repeat infringers), contact placeholder.
- `GET /legal/{doc}` serving the current version; publish the drafts as a new terms version over the placeholder from #14; re-acceptance: while the current version is not accepted, posting endpoints answer a 403 problem `terms-not-accepted` and `POST /me/terms` records the acceptance.
- Mark every draft "not legal advice, pending owner approval (#28)".

**Decisions:** D-029
<!-- /issue -->

<!-- issue:28 -->
### 28. Owner approves legal texts

Source: plan.md § 10
Done when: The owner comments in the issue that the terms, privacy policy and takedown policy are approved and names the contact email to publish.
Waits on: owner
Depends on: #27
Worker: owner

**Owner steps**
- Read the drafts in `docs/legal/`; decide whether a lawyer reviews them; request changes in #27 or approve here.
- Name the contact address for takedown notices and the store listing.

**Decisions:** D-029
<!-- /issue -->

<!-- issue:29 -->
### 29. Licensing review before opening beyond the team

Source: plan.md § 10
Done when: The owner adds a row to `docs/decisions-log.md` stating whether Watify stays non-commercial and closed, swaps to permissive models, or licenses the Essentia models, including the AGPL decision for the worker source.
Waits on: owner
Worker: owner

**Owner steps**
- Review: Essentia code AGPL-3.0 (network use: publish the worker source or license commercially), Essentia/Discogs-EffNet weights CC BY-NC-SA 4.0 (non-commercial only), Discogs taxonomy terms, AcoustID non-commercial terms, GPL/LGPL notices for ffmpeg and Chromaprint.
- Choose: stay non-commercial and closed; open the worker source; swap the analyzer (librosa or Beat This!, LAION-CLAP) via #13; or request a UPF licence.

**Decisions:** D-005, D-007, D-019
<!-- /issue -->

<!-- issue:30 -->
### 30. Web app skeleton, auth screens and API proxy

Source: plan.md § 11
Done when: `pnpm lint`, `pnpm typecheck`, `pnpm test` and `pnpm build` pass in `web/`, the generated client matches `backend/openapi.json`, and a Playwright smoke test in CI registers, verifies through the console mailer's link and logs in through the `/api` proxy.
Depends on: #2, #14
Worker: claude-sonnet-5-5 · medium

**What to change**
- Vite + React + TypeScript strict, TanStack Router (file routes) and Query, Tailwind + shadcn/ui, Sentry, error boundary, root layout with a player slot.
- `pnpm gen:api` with openapi-ts from `../backend/openapi.json`; CI fails when it is stale.
- Auth: access token in memory, silent refresh through the cookie on load and on 401; screens for register, verify, login, Google button, forgot and reset password, terms acceptance.
- `web/functions/api/[[path]].ts` exists since D-031 (forwards method, path, query, body, cookies and `Set-Cookie` to `API_ORIGIN`, never follows redirects); keep the Vite dev proxy identical.
- Accessibility: every control labelled, full keyboard use, dialogs with focus trap and Escape, `prefers-reduced-motion` respected (plan.md § 11).

**Decisions:** D-003, D-022, D-023, D-024, D-031
<!-- /issue -->

<!-- issue:31 -->
### 31. Persistent web audio player

Source: plan.md § 11
Done when: A Playwright test starts a track, navigates across three pages while playback continues, uses next and previous on a queue, and the API receives start and end listen events.
Depends on: #10, #18, #30
Worker: claude-opus-5-5 · medium

**What to change**
- One `HTMLAudioElement` owned by a player module in the root layout; Zustand store for queue, current index, shuffle, repeat, volume.
- Stream URL from `GET /tracks/{id}/stream` (JSON `{url, expires_at}`) set as the audio source, fetched again before `expires_at` or on a media error mid-session.
- Media Session API metadata and actions; keyboard shortcuts; canvas waveform from peaks with seek on click.
- Listen events: `start` on play, `end` with `listened_ms` and `reason` on completion, skip or stop; queued and flushed with `navigator.sendBeacon` on `pagehide` (`reason = close`).
- Player controls labelled for screen readers; waveform animation off under `prefers-reduced-motion`.

**Decisions:** D-018, D-021, D-024
<!-- /issue -->

<!-- issue:32 -->
### 32. Web upload flow

Source: plan.md § 11
Done when: A Playwright test uploads a fixture with title and cover, sees upload progress, waits for status ready, sees BPM, key and genre, and corrects genre and BPM.
Depends on: #9, #11, #23, #30
Worker: claude-sonnet-5-5 · medium

**What to change**
- Upload page: drag-and-drop or picker, client checks (audio type, ≤ 200 MB), metadata form, cover, terms gate.
- PUT to the presigned URL with progress (XMLHttpRequest or fetch with streams), then `complete`; status polling with backoff until ready, rejected or held.
- Accessible upload: the drop zone is also a labelled file button; progress announced to screen readers.
- Results panel: BPM (with double/half buttons), key, genre and style chips with an override form.

**Decisions:** D-017, D-024
<!-- /issue -->

<!-- issue:33 -->
### 33. Web discovery: home, search, browse, track and profile pages

Source: plan.md § 11
Done when: A Playwright journey searches, filters by BPM range, opens a track, sees More like this, likes it, adds it to a playlist, follows its uploader and sees that uploader's next upload in the feed.
Depends on: #19, #20, #21, #22, #23, #24, #25, #31
Worker: claude-sonnet-5-5 · medium

**What to change**
- Home (For you, Because you listened to, new from followed, popular by genre; onboarding genre picker for new users).
- Search with filters (genre, BPM range slider, key), genre and BPM browse pages, track page (waveform, metadata, More like this, comments), profile pages (uploads, playlists, follow), library (likes, playlists).
- Impression logging for recommendation shelves (#25).
- Accessibility: shelves and result lists keyboard-navigable, filter controls labelled.

**Decisions:** D-020, D-021, D-024
<!-- /issue -->

<!-- issue:34 -->
### 34. Web account, safety and admin screens

Source: plan.md § 11
Done when: Playwright tests cover changing the password, reporting a comment, an admin removing it from the moderation queue, blocking a user, and deleting an account from settings and from the public deletion page.
Depends on: #16, #21, #26, #27, #30
Worker: claude-sonnet-5-5 · medium

**What to change**
- Settings: profile, email, password, data export, delete account.
- Report and block dialogs on tracks, comments, profiles and playlists.
- Admin moderation queue (reports, held tracks with duplicate evidence), actions with confirmation, including playlist remove and restore and clearing a profile.
- Legal pages and the public account-deletion page (URL needed by Play Console, #39).

**Decisions:** D-029
<!-- /issue -->

<!-- issue:35 -->
### 35. Android skeleton, API client and sign-in

Source: plan.md § 12
Done when: `./gradlew lint testDebugUnitTest assembleDebug` passes in CI, the client is generated from `backend/openapi.json`, and on an emulator a user registers and logs in with email and with Google, tokens stored encrypted.
Blocked by: #17
Depends on: #14, #15
Worker: claude-sonnet-5-5 · high

**What to change**
- App module: Kotlin 2, Compose Material 3, single activity, Navigation Compose, Hilt, build variants `dev` (`http://10.0.2.2:8000`, cleartext only in dev) and `prod` (`https://<pages-domain>/api`, the same proxy the web uses, so a VPS move needs no app release; D-023).
- openapi-generator (kotlin, jvm-retrofit2, kotlinx_serialization) Gradle task from `../backend/openapi.json`.
- Auth: email and password screens, Credential Manager Google sign-in posting the ID token to `/auth/google/token`, tokens in DataStore encrypted with a Keystore-backed key, OkHttp authenticator refreshing on 401.
- ktlint and detekt; JUnit, MockK, Turbine, Robolectric set up.

**Decisions:** D-004, D-022, D-025
<!-- /issue -->

<!-- issue:36 -->
### 36. Android playback service with Media3

Source: plan.md § 12
Done when: On an emulator, playback continues for 10 minutes with the screen off and the app in the background, notification and lock-screen controls work, headphone disconnect pauses, and the Maestro flow `playback.yaml` passes.
Depends on: #10, #35
Worker: claude-opus-5-5 · high

**What to change**
- `PlaybackService : MediaSessionService` with ExoPlayer; manifest `foregroundServiceType="mediaPlayback"` and `FOREGROUND_SERVICE_MEDIA_PLAYBACK`; MediaController from the UI.
- Queue from any list screen; audio focus, becoming-noisy, SimpleCache (bounded, LRU) for streamed audio; stream URLs from the JSON stream endpoint, refreshed before `expires_at`.
- Mini player and full player screens; POST_NOTIFICATIONS asked in context.
- Listen events (`start`, `end`) queued locally and sent by ordinary (not foreground) WorkManager work.

**Decisions:** D-004, D-018, D-025
<!-- /issue -->

<!-- issue:37 -->
### 37. Android upload from device

Source: plan.md § 12
Done when: A Maestro or instrumented test picks a fixture audio file on the emulator, uploads it in the background with a progress notification until the track is ready, and a killed upload is retried.
Depends on: #9, #35
Worker: claude-sonnet-5-5 · high

**What to change**
- Storage Access Framework picker (`audio/*`), size check, metadata form and terms gate.
- WorkManager `CoroutineWorker` as a foreground job (type `dataSync`) streaming the content URI to the presigned PUT with OkHttp, progress notification, retry with backoff, then `complete` and status polling.

**Decisions:** D-017, D-025
<!-- /issue -->

<!-- issue:38 -->
### 38. Android discovery, library and safety screens

Source: plan.md § 12
Done when: A Maestro journey searches, filters by BPM, opens a track, sees More like this, likes it, adds it to a playlist, follows the uploader, reports and blocks a user and deletes the account in-app, on an emulator.
Depends on: #16, #19, #20, #21, #22, #23, #24, #25, #26, #36
Worker: claude-sonnet-5-5 · medium

**What to change**
- Home shelves, onboarding genres, search with filters, browse by genre and BPM, track detail (waveform, More like this, comments), library, profile and follow, settings with in-app account deletion, report and block flows.

**Decisions:** D-025, D-029
<!-- /issue -->

<!-- issue:39 -->
### 39. Google Play Console app and internal testing track

Source: plan.md § 12
Done when: The owner confirms the Play Console app exists with the Data safety form, the UGC declaration, the `mediaPlayback` (playback) and `dataSync` (uploads) foreground-service declarations, privacy-policy and account-deletion URLs completed, and the team added as internal testers.
Waits on: owner and Google
Blocked by: #28
Depends on: #34, #35, #47
Worker: owner

**Owner steps**
- Google Play developer account (one-time fee; identity verification by Google).
- Create the app; App content: privacy policy URL, Data safety form, content rating, UGC declaration, foreground service types `mediaPlayback` (background playback, #36) and `dataSync` (background uploads, #37) with justifications, account-deletion URL (web page from #34).
- Enable Play App Signing; create the upload key and store it as GitHub secrets `ANDROID_UPLOAD_KEYSTORE_BASE64`, `ANDROID_UPLOAD_KEYSTORE_PASSWORD`, `ANDROID_UPLOAD_KEY_ALIAS`, `ANDROID_UPLOAD_KEY_PASSWORD`; a service account JSON for publishing as `PLAY_SERVICE_ACCOUNT_JSON`. Names only in the issue.
- Upload the first signed AAB by hand in Play Console: the Play Developer API cannot create an app's first release; #48 automates the releases after it.
- Internal testing track with the team's accounts.

**Decisions:** D-025, D-029
<!-- /issue -->

<!-- issue:40 -->
### 40. Test strategy and CI test layers

Source: plan.md § 13
Done when: pytest is split into `tests/unit` and `tests/integration` (integration needs `TEST_DATABASE_URL` and always runs in CI), CI reports coverage with an 80% gate on `watify/domain`, and `docs/testing/strategy.md` matches the layers in `.github/workflows/ci.yml`.
Depends on: #4
Worker: claude-sonnet-5-5 · medium

**What to change**
- No compose test stack (D-031): CI service containers (Postgres now, SeaweedFS with #8) are the integration environment; developers run unit tests natively and point `TEST_DATABASE_URL` at a Neon dev branch for integration tests.
- pytest layout `tests/unit`, `tests/integration`, `tests/e2e`; coverage gate 80% on `watify/domain`.
- Keep `docs/testing/strategy.md` in sync with what actually runs.

**Decisions:** D-026, D-031
<!-- /issue -->

<!-- issue:41 -->
### 41. API contract tests

Source: plan.md § 13
Done when: A CI job runs Schemathesis against the API container from `backend/openapi.json` with zero 5xx responses, and the oasdiff check fails a test PR that removes a response field.
Depends on: #9, #14, #40, #45
Worker: claude-sonnet-5-5 · medium

**What to change**
- Schemathesis (GitHub Action against the API started in CI) with an authenticated test user and OpenAPI links for the track lifecycle.
- oasdiff breaking-change check comparing the PR's `openapi.json` with main's.

**Decisions:** D-026
<!-- /issue -->

<!-- issue:42 -->
### 42. Web E2E suite in CI

Source: plan.md § 13
Done when: The Playwright suite runs in CI against the API and web started in the job (Postgres service container), on main and nightly, uploads traces on failure, and passes.
Depends on: #40, #45
Worker: claude-sonnet-5-5 · medium

**What to change**
- Playwright config pointing at the web dev server started in the job; shared auth state; console-mailer helper for verification links; fixtures from #7.
- Workflow on main and nightly (not on every PR, to save minutes); traces and videos as artifacts on failure only.

**Decisions:** D-026, D-027
<!-- /issue -->

<!-- issue:43 -->
### 43. Android E2E with Maestro

Source: plan.md § 13
Done when: A `workflow_dispatch` run boots an emulator on a Linux runner, installs the debug build against the API started in the job and passes all Maestro flows.
Depends on: #36, #37, #38, #45
Worker: claude-sonnet-5-5 · medium

**What to change**
- Maestro flows in `android/maestro/` (login, playback, upload, discovery journey, safety).
- Workflow: KVM-enabled Linux runner, emulator action, API and Postgres started in the job, debug APK, Maestro run, artifacts on failure; on demand and before releases only.

**Decisions:** D-025, D-026
<!-- /issue -->

<!-- issue:44 -->
### 44. Load test with k6

Source: plan.md § 13
Done when: A manual workflow runs k6 against the API started in the job with the browse, search, stream-URL and upload scenarios and p95 thresholds, and the results are recorded in `docs/testing/load-results.md`.
Depends on: #10, #22, #23
Worker: claude-sonnet-5-5 · low

**What to change**
- k6 scripts in `infra/k6/` run by the `grafana/setup-k6-action` in a `workflow_dispatch` workflow; scenarios at the MVP scale (for example 50 virtual users); thresholds p95 < 300 ms for JSON endpoints.
- Run before the VPS move and before launch; never against production without the owner's yes.

**Decisions:** D-026
<!-- /issue -->

<!-- issue:45 -->
### 45. Pull-request CI pipeline

Source: plan.md § 14
Done when: A PR touching only `web/` runs only web jobs plus ci-gate, a PR touching `backend/` runs backend jobs, ci-gate is green only when every triggered job passes, the openapi drift check fails on a stale `openapi.json`, and measured minutes per run are recorded in `docs/operations/ci-minutes.md`.
Depends on: #40
Worker: claude-sonnet-5-5 · medium

**What to change**
- `.github/workflows/ci.yml` exists since D-031 (changes detection, backend with a Postgres service, image builds with an API `/healthz` check, web, openapi drift, `ci-gate`). Left: unit tests in the web job once #30 adds them, the android job (lint, unit, assembleDebug, JDK 21, Gradle cache) when Android work starts (#35), a test PR proving the path filters, and `docs/operations/ci-minutes.md`.
- Concurrency groups cancelling superseded runs.

**Decisions:** D-007, D-027, D-031
<!-- /issue -->

<!-- issue:46 -->
### 46. Security scanning

Source: plan.md § 14
Done when: Dependabot opens update PRs for uv, npm, gradle, docker and actions, Semgrep, Trivy and gitleaks run on PRs, and a test branch with a fake key is flagged by gitleaks.
Depends on: #45
Worker: claude-haiku-5-5 · medium

**What to change**
- `.github/dependabot.yml` (weekly, grouped minor and patch updates).
- Workflow jobs: Semgrep Free, Trivy on built images (fail on fixable HIGH and CRITICAL), gitleaks on the diff.

**Decisions:** D-007, D-027
<!-- /issue -->

<!-- issue:47 -->
### 47. Continuous deployment to the free tier

Source: plan.md § 14
Done when: Merging to main deploys API, worker and web, runs migrations once, and `/api/healthz` on the Pages domain reports the merged commit SHA; redeploying the previous SHA rolls back.
Blocked by: #49
Depends on: #5, #6, #11, #45, #57
Worker: claude-opus-5-5 · high

**What to change**
- `infra/fly.api.toml` and `.github/workflows/deploy.yml` exist since D-031 (API remote build with `--ha=false` and `RELEASE_SHA`, Pages deploy, `/api/healthz` smoke test for the SHA, manual rollback by SHA, repository secrets). Left:
- `release_command = "alembic upgrade head"` in `infra/fly.api.toml` (#6).
- `infra/fly.worker.toml`: Flycast only, `auto_stop_machines = "off"`, `auto_start_machines = true` (the machine stops only when the process exits, #5), size from #57; deploy job for it; `WORKER_WAKE_URL` on the API.
- Sentry release in the deploy; `PROXY_SHARED_SECRET` staged on Fly and set on Pages (#14).
- `docs/operations/deployment.md` rollback steps (redeploy the previous SHA; migrations are expand/contract).

**Decisions:** D-006, D-023, D-027, D-031
<!-- /issue -->

<!-- issue:48 -->
### 48. Android release pipeline

Source: plan.md § 14
Done when: Pushing the tag `android-v0.1.0` builds a signed AAB in CI and it appears in the Play internal testing track.
Blocked by: #39
Depends on: #35, #45
Worker: claude-sonnet-5-5 · medium

**What to change**
- Workflow on tags `android-v*`: decode the upload keystore from secrets, `bundleProdRelease`, version code from the run number, upload to the internal track (Gradle Play Publisher), Sentry release with mapping file.

**Decisions:** D-025, D-027
<!-- /issue -->

<!-- issue:49 -->
### 49. External accounts and secrets

Source: plan.md § 15
Done when: The owner confirms in the issue that the Cloudflare, Neon, Fly.io, Sentry, email-provider and AcoustID accounts listed in the body exist and each named secret is set as a GitHub repository secret (D-031).
Waits on: owner
Worker: owner

**Owner steps** (write only secret names in the issue, never values)
- Cloudflare: R2 bucket `watify-media` (location Europe), R2 access key (`R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_ENDPOINT`), Pages project `watify` (`CLOUDFLARE_API_TOKEN` scoped to Pages and R2, `CLOUDFLARE_ACCOUNT_ID`).
- Neon: done 2026-12-03 (project linked with `neon.ts`, `eu-central-1`, PostgreSQL 18.7, database `neondb`); left: `DATABASE_URL` secret set to the direct (unpooled) connection string.
- Fly.io: organisation with a payment card (Free plan), apps `watify-api` and `watify-worker` in `fra`, deploy token (`FLY_API_TOKEN`); app secrets are staged by the deploy workflow from the repository secrets.
- Sentry: projects api, worker, web, android (`SENTRY_DSN_*`, `SENTRY_AUTH_TOKEN`).
- Transactional email provider with a free tier and SMTP (`SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD`, `MAIL_FROM`).
- AcoustID application key (`ACOUSTID_API_KEY`), non-commercial use.
- App secrets: `JWT_SIGNING_KEYS`, `CRON_SHARED_SECRET`, `PROXY_SHARED_SECRET` (#14), `BACKUP_AGE_RECIPIENT` (public key; the private key stays offline with the owner).
- Read-only tokens for the weekly budget check (#50): `NEON_API_KEY_BUDGET`, `CLOUDFLARE_BUDGET_TOKEN` (account analytics and R2 read), `FLY_READONLY_TOKEN`.

**Decisions:** D-006, D-010, D-019, D-027, D-028, D-031
<!-- /issue -->

<!-- issue:50 -->
### 50. Observability and free-tier budget check

Source: plan.md § 15
Done when: A test error from API, worker, web and Android each shows in Sentry with release set to the commit SHA, and the weekly budget workflow prints Neon storage and compute-hours, R2 storage and Fly usage with warnings at the D-006 thresholds.
Blocked by: #49
Depends on: #30, #35, #47
Worker: claude-sonnet-5-5 · medium

**What to change**
- Sentry release and environment tags in all four components; PII scrubbing.
- `.github/workflows/budget.yml` (weekly and on demand): calls the Neon, Cloudflare and Fly APIs with read-only tokens, prints usage and opens or updates a GitHub issue when a threshold is crossed: the D-006 move triggers (Neon storage > 800 MB, Neon compute-hours > 80 of 100, Fly bill > $5, median wait from `uploaded` to `ready` > 10 minutes over the week) and a cost warning for R2 storage > 8 GB of the free 10 GB.

**Decisions:** D-006, D-028
<!-- /issue -->

<!-- issue:51 -->
### 51. Nightly backups and restore drill

Source: plan.md § 15
Done when: The nightly workflow stores an age-encrypted pg_dump in R2 `backups/` with 14-day retention, and the documented restore of the latest dump into a fresh Neon branch succeeds with matching row counts.
Blocked by: #49
Depends on: #47
Worker: claude-sonnet-5-5 · medium

**What to change**
- `.github/workflows/backup.yml` (nightly): `pg_dump -Fc` of Neon with the matching client version, encrypt with `age` to `BACKUP_AGE_RECIPIENT`, upload to `backups/YYYY-MM-DD.dump.age`.
- `docs/operations/backups.md`: restore steps into a fresh Neon branch (`neon checkout restore-drill --create`), row-count check script, monthly drill log.
- Media: `pg_dump` does not cover audio. After originals are deleted (D-016) the R2 stream files are the only copy, in the same account as the backups. Record the owner's choice in the doc: mirror `tracks/` to a second provider (for example Backblaze B2, 10 GB free) with a nightly sync, or accept the risk for the beta.

**Decisions:** D-028
<!-- /issue -->

<!-- issue:52 -->
### 52. VPS migration runbook and dry run

Source: plan.md § 15
Done when: `docs/operations/vps-migration.md` covers provisioning, `infra/compose.prod.yaml` with Caddy, the data move, the proxy switch and rollback, and a dry run with a restored backup on a local VM or compose passes the smoke test.
Depends on: #47, #51
Worker: claude-sonnet-5-5 · high

**What to change**
- `infra/compose.prod.yaml`: API, worker (always on), Postgres with the same major and pgvector, Caddy for TLS; volumes and resource limits for a 2 vCPU / 4 GB x86 VPS.
- `infra/vps/cloud-init.yaml`: Docker, ufw, unattended upgrades, a deploy user.
- Runbook: provision, deploy images (GHCR with retention or Fly registry pull), freeze writes (a maintenance flag that makes the API answer 503 to writes), pg_dump from Neon, pg_restore, switch `API_ORIGIN` in the Pages Function (web and Android both reach the API through it, D-023), smoke test, rollback by switching back.
- Hostname for the VPS origin, needed by Caddy for TLS: buy a domain (about $10/year) or use an IP-based name such as sslip.io; record the choice in the decisions log.

**Decisions:** D-006, D-027, D-028
<!-- /issue -->

<!-- issue:53 -->
### 53. Closed beta launch decision

Source: plan.md § 15
Done when: The owner ticks every item of the launch checklist in the issue and confirms the first beta users are invited.
Waits on: owner
Blocked by: #28, #29, #49
Depends on: #34, #44, #47, #48, #50, #51
Worker: owner

**Launch checklist**
- [ ] Legal texts approved (#28) and published in the app.
- [ ] Licensing review recorded (#29).
- [ ] Deploy pipeline green and rollback tested (#47).
- [ ] Backups running and one restore drill done (#51).
- [ ] Sentry receiving events; budget check running (#50).
- [ ] Moderation queue has a named moderator and a response time.
- [ ] Android internal testing build installable (#48).
- [ ] Load test results acceptable (#44).

**Decisions:** D-009, D-029
<!-- /issue -->

<!-- issue:57 -->
### 57. Spike, account part: Neon, Fly, R2, Pages

Source: plan.md § 1
Done when: `docs/spikes/001-free-tier.md` records assumptions 2, 3, 4 and 6 below, and the real-machine part of assumption 1, as confirmed or refuted, each with the command or page used and measured numbers; every refuted one has a new row in `docs/decisions-log.md`, and the worker machine size is written down for #47.
Blocked by: #49
Depends on: #3
Worker: claude-opus-5-5 · high

The checks that need the Neon, Fly.io and Cloudflare accounts. The local part, with the same numbering, is #3.

**Assumptions to check (research marked them unconfirmed or risky)**
1. Real machines: CPU time and peak RAM for a 4-minute track with the essentia analyzer image from #3, on Fly shared-cpu-1x 1 GB and shared-cpu-2x 2 GB in `fra`. Pick the worker size.
2. Neon: how long scale-to-zero takes to resume (first query after idle), measured from a Fly machine in `fra`; Neon scales to zero after the worker exits. PostgreSQL 18.7 with `vector`, `pg_trgm`, `unaccent` and `citext` in `eu-central-1` is already confirmed (#3); only cite it.
3. Fly: a stopped worker machine autostarts on an HTTP request to its Flycast address; the machine stops when the process exits; the API machine auto-stops; total monthly cost at the expected load stays within the $5 allowance.
4. R2: presigned PUT from a browser with the CORS rule; presigned GET with a Range header returns 206; whether a `Content-Type` pinned in the presigned PUT is enforced.
6. The Pages Function forwards `/api/*` with cookies and `Set-Cookie` intact, and a `SameSite=Lax` refresh cookie works in Chrome, Firefox and Safari on `watify.pages.dev`.

Already in place on 2026-12-03 (cite in the write-up): the API runs on Fly (`watify-api`) and the web on Pages (`watify`), and a green push to main deploys both with the `/api/healthz` smoke test passing.

**Implementation recommendation**
- Throwaway apps, buckets and code live in `spikes/` or carry a `spike-` prefix, and are deleted after the write-up; only the write-up and decision rows stay.
- Run measurements from GitHub Actions (`workflow_dispatch`) or the Fly and Cloudflare dashboards; developer machines have no Docker and no flyctl (D-031).

**Decisions:** D-006, D-014, D-015, D-016, D-023, D-027, D-031
<!-- /issue -->
