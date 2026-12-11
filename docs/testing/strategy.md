# Test strategy

> **Issue #40 keeps this file in sync** with the backend test layers in [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml), job `backend`. Layers other than the backend ones are still planned and carry their issue number.

Developers need no Docker (D-031): unit tests run natively, and CI runs everything that needs Postgres, SeaweedFS or image builds in service containers (D-026, D-027). Sources: [plan.md § 13 and § 14](../../plan.md), D-026 and D-027 in [the decisions log](../decisions-log.md), and the issues in [the approved split](../plan/issues.md). Requirements under test: [functional](../requirements/functional.md) and [non-functional](../requirements/non-functional.md).

## Layers and tools

| Layer | Tool | Runs against | What it proves | Issue |
|---|---|---|---|---|
| Backend unit | `pytest tests/unit` | Pure Python, no services, no environment variables | Domain rules: state machine, token rotation, taste-vector maths, MMR, BPM buckets; the app against fakes; settings, logging, offline migration SQL | #4, #40 |
| Backend integration | `pytest tests/integration` | `TEST_DATABASE_URL` (Postgres + pgvector service container in CI, a Neon dev branch locally) and `TEST_S3_ENDPOINT` (SeaweedFS service container in CI); console mailer | SQL, migrations, presigned URLs with Range, email flows, queue and wake | #5, #8, #14, #40 |
| Migrations | Alembic in CI (`ci.yml` step "Migrations upgrade, downgrade, upgrade") | Fresh `pgvector/pgvector` service container | `upgrade head`, `downgrade base`, `upgrade head` all succeed | #6 |
| Audio and analysis | pytest on generated and CC0 fixtures | Worker image | -14 ± 1 LUFS, AAC-LC near 160 kbps, 1,000 peaks, BPM within ± 2 or flagged half/double, genre per fixture, duplicates held | #10, #11, #12 |
| Images | `ci.yml` job `images` (when the Dockerfiles, the locks or the compose files change, and on main, D-057) | Real API and worker images built with buildx, then the compose stack started from them (D-056) | Both images build, the API image answers `/healthz` with the commit in `X-Release`, and the stack uploads and analyses a fixture | #40, #45, #91 |
| Contract | Schemathesis + oasdiff | Native API in `web-e2e` from `backend/openapi.json`; oasdiff in `prepare` against `origin/main` (D-063) | No 5xx on generated requests; oasdiff fails a removed response field (ERR) | #41 |
| Web unit | Vitest + Testing Library + MSW | jsdom | Components, player store, client usage | #30 |
| Web E2E | Playwright | API and web started in the CI job, through `/api` | Journeys: register via the console mailer's link, persistent player, upload, discovery, safety and admin | #30 to #34, #42 |
| Android unit and UI | JUnit, MockK, Turbine, Robolectric | JVM | ViewModels, repositories, authenticator, Compose screens | #35 |
| Android E2E | Maestro flows in `android/maestro/` | Emulator against the API started in the CI job | Login, playback, upload, discovery journey, safety | #36 to #38, #43 |
| Recommendations | `python -m watify.recs.evaluate` | Seed data, synthetic sessions | hit-rate@10 above the popularity baseline | #25 |
| Benchmarks | pytest marker `benchmark` (`test_search_benchmark.py`, `test_similar.py`) over the 10,000-track seed | Postgres service container in CI (step "Benchmarks" of job `backend`, only when search, recs, the seed or these tests change, and on main, D-057); any `TEST_DATABASE_URL` locally | Search p95 under 200 ms, similar p95 under 100 ms, kNN recall | #22, #24 |
| Load | k6 binary from `grafana/setup-k6-action`, scripts in `infra/k6/`, manual workflow `load.yml` (D-064) | API started in the workflow job on a local Postgres and SeaweedFS | p95 thresholds for browse, search, stream URL, upload | #44 |
| Security | gitleaks, Semgrep Free, Trivy, Dependabot | Diff, source, images, manifests | No secrets, no fixable HIGH or CRITICAL image findings | #46 |

### Backend test layout

```
backend/tests/
  conftest.py       shared fixtures and helpers (make_settings, make_client, app, client); both layers use it
  database.py       Alembic and scratch-database helpers for integration tests
  unit/             no services; runs everywhere
  integration/      needs TEST_DATABASE_URL and/or TEST_S3_ENDPOINT
```

**Where a new test goes:** if it needs Postgres or S3 (`TEST_DATABASE_URL`, `TEST_S3_ENDPOINT`), it goes in `tests/integration/`; every other test goes in `tests/unit/`. Shared fixtures go in `tests/conftest.py`, never in a layer folder.

- Everything under `tests/integration/` is marked `integration` automatically. Locally, such a test skips when its variable is unset (use `@needs_database` from `tests/database.py`, the `migrated_database_url` fixture, or a `skipif` on the S3 variable).
- In CI, `WATIFY_REQUIRE_INTEGRATION=1` is set. Then `pytest` aborts if `TEST_DATABASE_URL` or `TEST_S3_ENDPOINT` is missing, and any integration test that skips is reported as a failure, so a silent skip cannot turn CI green.
- `tests/e2e/` (full stack through the real API and web) does not exist yet; it arrives with the Playwright work (#42).

## What runs where

| Suite | Local | PR CI | main | Nightly | On demand | Before release or move |
|---|---|---|---|---|---|---|
| Backend lint, types (ruff, pyright), unit with coverage gate, integration | yes (integration when the variables are set) | yes, when `backend/` changes | yes | | | |
| Migrations up/down/up | yes | yes, when `backend/` changes | yes | | | |
| Docker image builds (buildx, GHA cache) | yes | yes, per changed component | yes, then pushed | | | |
| `openapi.json` drift check | yes | yes | yes | | | |
| Contract (Schemathesis, oasdiff) | yes | yes | yes | | | |
| Web lint, typecheck, unit, build | yes | yes, when `web/` changes | yes | | | |
| Web E2E (Playwright) | yes | yes, when `web/` or `backend/` changes (D-057) | yes | yes (`ci.yml` `schedule`, skipped when `main`'s HEAD already passed one) | yes (`workflow_dispatch`) | yes |
| Android lint, unit, Robolectric, assembleDebug | yes | yes, when `android/` changes | yes | | | |
| Android E2E (Maestro on emulator) | yes | no | no | no | yes (`workflow_dispatch`) | yes, before releases |
| Recommendation evaluation | yes | yes, on seed data | yes | | | |
| Search and similar benchmarks | yes | no | no | no | yes | yes, before launch |
| k6 load | yes | no | no | no | yes | yes, before the VPS move and before launch |
| Security scans | pre-commit gitleaks | yes | yes | Dependabot weekly | | |

One always-running `ci-gate` job is green only when every triggered job passed; path filters keep unrelated jobs off a PR (D-027, #45). Main and nightly placement of Playwright comes from #42; Maestro only on demand and before releases comes from D-026 and #43.

## Commands

From [AGENTS.md](../../AGENTS.md) and D-031 (no Docker on developer machines):

| Purpose | Command |
|---|---|
| Run the API locally | `uv run uvicorn --factory watify.api:create_app --reload` in `backend/` (on Windows add `--loop asyncio:SelectorEventLoop`) |
| Backend unit tests | `uv run pytest tests/unit` in `backend/` |
| Backend all tests | `uv run pytest -rs` in `backend/` (integration tests skip unless `TEST_DATABASE_URL` / `TEST_S3_ENDPOINT` are set) |
| Backend coverage gate, as CI runs it | `uv run pytest tests/unit --cov=watify.domain --cov-report=term-missing --cov-fail-under=80` in `backend/` |
| Backend integration, as CI runs it | `WATIFY_REQUIRE_INTEGRATION=1 uv run pytest tests/integration -rs` with both variables set |
| Backend lint and types | `uv run ruff check . && uv run ruff format --check .` and `uv run pyright` in `backend/` |
| Web lint, types, build | `corepack pnpm lint`, `corepack pnpm typecheck`, `corepack pnpm build` in `web/` |
| Load test | the manual k6 workflow `load.yml` (#44, D-064), Actions, Run workflow |
| Seed data | `uv run python -m watify.seed` in `backend/` (add `--tracks 10000` for benchmarks, #7) |
| Clean reset | recreate your Neon dev branch (#2) |
| Planning package check (exists now) | `sh ./verify` |

Native commands a component may also document in its README: `uv run pytest` (backend), `pnpm lint`, `pnpm typecheck`, `pnpm test`, `pnpm build` (web, #30), `./gradlew lint testDebugUnitTest assembleDebug` (Android, #35).

## Fixtures and their licensing

| Fixture | How it is made | Licence record | Used by |
|---|---|---|---|
| Click tracks at 90, 120, 128 and 174 BPM | Generated by ffmpeg in `backend/tests/fixtures/generate.py` | Generated, no licence issue | BPM tests (#11) |
| Sine and noise clips | Generated by ffmpeg | Generated | Transcode, loudness, peaks (#10) |
| A long file and an over-limit file | Generated | Generated | Rejection tests (#9, #10) |
| A re-encoded MP3 copy of a fixture | Generated | Generated | Unused since D-062 dropped the duplicate check |
| A few CC0 music tracks, one for each of several top-level genres | Downloaded once | Source URL, licence and expected genre in `backend/tests/fixtures/LICENSES.md` | Genre tests (#11) |
| Seed users, tracks, analysis rows (fake vectors allowed), likes, follows, playlists, listen events | `python -m watify.seed` | Synthetic | API tests, benchmarks, E2E (#7) |

Research could not confirm the terms of common free-music sites (the Free Music Archive legal page returned 404; Jamendo and Freesound terms were not read), so only tracks with a clear CC0 statement go in, each recorded in `LICENSES.md` ([ops research § 3](../../results/ops-researcher.md)).

## Coverage gates

`watify/domain` holds pure domain rules and starts nearly empty. Coverage is measured on the package itself, so a file with no tests counts as 0%. An empty package passes (nothing to cover); the gate bites as soon as domain code lands without tests. `tests/unit/test_domain_purity.py` also keeps framework imports out of it.

| Component | Gate | Source |
|---|---|---|
| Backend `watify/domain` | at least 80% line coverage, measured on the unit tests: `ci.yml` step "Unit tests, 80% coverage gate on watify/domain" runs `pytest tests/unit --cov=watify.domain --cov-report=term-missing --cov-fail-under=80` and fails below it | D-026, #40 |
| Web | none decided | open question |
| Android | none decided | open question |

## Performance and load

| Check | Budget | Where | Source |
|---|---|---|---|
| Search | p95 under 200 ms on 10,000 seeded tracks | Local benchmark, `EXPLAIN ANALYZE` notes in the PR | plan.md § 8, #22 |
| More like this | p95 under 100 ms at 10,000 tracks, `hnsw.ef_search` recorded | CI: `tests/integration/test_similar.py` on every backend run, table in the job summary | plan.md § 9, #24, D-050 |
| For you offline evaluation | hit-rate@10 above the popularity baseline on held-out synthetic sessions, 10,000 seeded tracks | CI: `tests/integration/test_recs_evaluate.py` runs `python -m watify.recs.evaluate` on every backend run, report in the job summary | plan.md § 9, #25, D-058 |
| k6 scenarios | p95 under 300 ms for JSON endpoints, about 50 virtual users | API started in the workflow job (`load.yml`); results in `docs/testing/load-results.md` | #44, D-064 |

k6 is never run against production without the owner's yes (#44). If search misses its budget, Meilisearch is considered (D-020).

### More like this: first measurement (#24, D-050)

CI's backend job, GitHub's `ubuntu-24.04` runner, Postgres 18.7 with pgvector 0.8.7 in the `pgvector/pgvector:pg18` service container, 2026-12-04. 10,000 seeded tracks (seeding took 16 s), 200 query tracks, 100 candidates fetched, `hnsw.iterative_scan = relaxed_order`, default HNSW build (`m = 16`, `ef_construction = 64`). Recall is against a sequential scan of the same query; kNN times are the database call with filters, from Python.

| `hnsw.ef_search` | recall@10 | recall@100 | kNN p50 ms | kNN p95 ms | Harder vectors: recall@100 | Harder: kNN p95 ms |
|---|---|---|---|---|---|---|
| 40 | 1.000 | 1.000 | 5.9 | 8.8 | 0.998 | 2.7 |
| 64 | 1.000 | 1.000 | 6.2 | 7.1 | 1.000 | 2.1 |
| **100 (default)** | 1.000 | 1.000 | 6.4 | 7.1 | 1.000 | 2.5 |
| 200 | 1.000 | 1.000 | 6.0 | 6.6 | 1.000 | 2.3 |
| 400 | 1.000 | 1.000 | 7.5 | 8.9 | 1.000 | 5.5 |
| exact (sequential scan) | 1.000 | 1.000 | 107.3 | 121.3 | | |

- **Final run of #24** (CI run 47556486060, 2026-12-05, after the seed moved to one cluster and offset per block of 20 tracks, 23 clusters, so candidates span uploaders): at the default `ef_search` 100, recall@10 **0.998** and kNN p95 **7.1 ms**; `GET /tracks/{id}/similar` p95 **29.5 ms** (budget < 100 ms). The table above is the first run, on the earlier seed.
- "Harder vectors" is a separate 10,000-vector table with three times the seed's noise and no uploader structure, queried without filters, so true neighbours are near-ties inside clusters of about 250; recall@10 was 1.000 at every value.
- `GET /tracks/{id}/similar` end to end (signed in, through the test client, ten tracks with their JSON): p50 26.9 ms, **p95 36.2 ms**, max 242.3 ms; budget p95 < 100 ms. Most of the time after the kNN is the per-track analysis and media lookups of the track JSON.
- At this size recall saturates from `ef_search` 64, and the kNN cost hardly moves up to 200. The default 100 is at least the 100 candidates, so the first HNSW pass already covers the over-fetch and iterative scanning only runs when filters drop rows. Synthetic embeddings are easier than real ones: measure again on real embeddings once the catalogue has them, and when it passes about 20,000 tracks (`hnsw.max_scan_tuples`).

### For you: offline evaluation (#25, D-058)

`python -m watify.recs.evaluate` on the 10,000-track seed: 500 synthetic listeners (200 before D-061), each with 3 random anchor tracks whose 40 nearest neighbours are its favourites; 30 distinct listens per session (75 % favourites, completed; 25 % drawn by play count, half skipped); the first 24 stored as listens, the last 6 held out, their completed tracks the targets. hit-rate@10 is the share of listeners with a target in the top 10; recall@10 the mean share of their targets found. The popularity baseline is the 10 most played tracks the listener has not played or liked. Everything runs in one rolled-back transaction.

CI run 47856724847 (2026-12-07, GitHub's `ubuntu-24.04` runner, Postgres 18.7, pgvector 0.8.7, 10,005 seeded tracks with embeddings, seed 25, defaults `SIMILAR_CANDIDATES` 100, `SIMILAR_EF_SEARCH` 100, `SIMILAR_MMR_LAMBDA` 0.7). Times are the database calls from Python inside the evaluation's transaction.

| Method | listeners scored | hit-rate@10 | recall@10 | p50 ms | p95 ms |
|---|---|---|---|---|---|
| **For you (as served)** | 200 | **0.100** | 0.019 | 53.0 | 69.6 |
| For you without MMR (lambda 1, ablation) | 200 | 0.120 | 0.025 | 57.0 | 76.3 |
| Popularity baseline | 200 | 0.075 | 0.013 | 25.3 | 30.0 |

- For you beats the baseline (20 listeners with a hit against 15) and covered 7.5 % of the catalogue across the 200 listeners; the evaluation took 36 s. The first run (47853966855, before the popular candidates were ranked before reading their embeddings) gave 0.105 against 0.075, with For you at 192 ms p50.
- The task is hard by construction: half of each favourite neighbourhood is cluster mates from other uploaders' blocks, which the taste cannot tell from the rest of the cluster (seed layout, D-050), and MMR with the two-per-uploader cap spreads the top 10 over blocks. Without MMR the same candidates score 0.120: on this data the diversity costs about a sixth of the hits. Tune lambda and the blend on real listens, not on this.
- `GET /me/recommendations?shelf=for_you` for a new user with three onboarding genres (20 items, signed in, through the test client): p50 164.4 ms, **p95 202.7 ms** (JSON budget p95 < 300 ms, #44). The genre filter needs the effective-genre join for every visible track, and the 20 tracks' JSON adds the per-track analysis and media lookups.
- `GET /tracks/{id}/similar` in the same run, now logging impressions when signed in: p95 62.2 ms (budget 100 ms).

## Mobile E2E

- Flows in `android/maestro/`: login, playback (`playback.yaml`), upload, discovery journey, safety (#36, #43).
- Workflow: `workflow_dispatch` on a KVM-enabled Linux runner, emulator action, the API started in the job, debug APK, Maestro run, artifacts on failure only (#43).
- Runs on demand and before each `android-v*` release, never on every PR, to save Actions minutes (D-026).
- Maestro's licence and platform list were not stated on the pages research read (**unconfirmed**).

## Actions minutes budget

| Item | Minutes a month | Source |
|---|---|---|
| Allowance on a private GitHub Free repo | about 2,000 Linux minutes ($12 of compute) | D-007 |
| Expected total | about 1,200 | plan.md § 14, D-027 |
| Nightly backups | about 60 | D-028 |
| Measured per run | recorded in `docs/operations/ci-minutes.md` | #45 |

Levers when the budget is tight: path filters, buildx GHA cache, Playwright only on main and nightly, Maestro only on demand, concurrency groups that cancel superseded runs (#42, #43, #45). Emulator runs are the most expensive; macOS runners are not needed while mobile is Android-only (D-004, D-007).

## Tool licences

Schemathesis is MIT. Research did not confirm the licences of Playwright, k6 and Trivy from the pages read (**unconfirmed**); the licensing review (#29) checks the ones that ship or run in CI.

## Open questions

1. Coverage gates for `web/` and `android/`.
2. Schemathesis runs on every push where `web-e2e` runs (D-063); the image builds stay path-filtered (D-057). #45 measures the minutes.
3. Fixed thresholds for the recommendation evaluation beyond "above the popularity baseline".

## Contract checks (D-063)

- **Schemathesis** (`uvx schemathesis@4.35.3`) runs in `web-e2e` after Playwright against the native API with the committed `backend/openapi.json`: seed 41, 50 examples per operation, examples, coverage, fuzzing and stateful phases, check `not_a_server_error`. The test user comes from `infra/contract/make_user.py`. Left out and covered by integration tests: `logout`, `deleteMe`, `changePassword`, `changeEmail`, `refreshTokens`, `runCron`, the `admin` tag.
- **oasdiff** (v1.43.0) runs in `prepare` on a branch whose `backend/openapi.json` differs from `origin/main`, and fails on ERR (a removed required response property, a removed operation, a new required request field).
- **Run it locally:** start the API as in [local-dev.md](../operations/local-dev.md), run `python3 infra/contract/make_user.py token.env` with `API_LOG_FILE` set to the API's JSON log, load `token.env`, then the `uvx schemathesis@4.35.3 run ...` command from the `web-e2e` step with `--url` pointing at your API.
