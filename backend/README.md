# backend

The Watify API (FastAPI) and the audio analysis worker. They are one Python project, package `watify`, built into two images (D-012, D-013).

| Path | What it is |
|---|---|
| `src/watify/api/` | the HTTP API: `create_app()` factory, request middleware, problem+json errors, pagination, one router per domain in `routers/` |
| `src/watify/settings.py` | configuration, read only from environment variables (names in the root `.env.example`) |
| `src/watify/logs.py` | structlog JSON logging |
| `src/watify/db.py` | SQLAlchemy 2 async engine (psycopg 3), the per-request session, and the schema `metadata` with its naming convention |
| `src/watify/migrations/` | Alembic environment and the migrations in `versions/` (schema v1: `0001_baseline.py`; accounts and terms: `0002_accounts_terms.py`; the job queue: `0003_procrastinate_queue.py`, from the copy of Procrastinate's schema in `sql/`); configured by `alembic.ini` |
| `src/watify/accounts/` | email and password accounts (#14): argon2id passwords, access JWTs and opaque tokens, in-process rate limits and the trusted client IP, terms acceptance, account emails; `deps.py` holds `current_user` and `require_current_terms` for other routers |
| `src/watify/mail.py` | outgoing email: console sender (local, tests) and SMTP sender (`MAIL_BACKEND`) |
| `src/watify/queue.py` | the job queue on Procrastinate (D-015, D-035): `@task`, `enqueue`, `enqueue_and_wake`, retries with backoff, the periodic jobs of `POST /internal/cron` |
| `src/watify/worker.py` | `python -m watify.worker`: runs the jobs, serves `POST /wake` and `GET /healthz`, exits when idle if `WORKER_EXIT_WHEN_IDLE_SECONDS` is set |
| `src/watify/domain/tracks.py` | the track state machine (`ALLOWED`, `check_transition`) and the upload rules: 200 MiB limit, audio and image signatures, quota window (D-037) |
| `src/watify/tracks/` | uploads and tracks (#9): `service.py` (drafts, `complete`, publish, `change_status`, the only writer of `tracks.status`), `arrival.py` (the worker finishes uploads whose client is gone, D-074), `editing.py` (edit, renew, discard, D-075), `processing.py` (the `TrackProcessor` hook and the state changes around it), `transcode.py` (the processor, #10: ffprobe, loudness, AAC, peaks, WebP covers; needs `ffmpeg` and `ffprobe` on PATH), `jobs.py` (task `tracks.process_track` and the periodic `tracks.delete_stale_drafts`, `tracks.requeue_uploaded`, `tracks.delete_expired_originals`) |
| `src/watify/visibility.py` | `track_visible(alias)`: the one SQL condition every track read uses (owner always; others only published and public) |
| `src/watify/search_index.py` | keeps `tracks.search_document` current: refresh after writes, reindex after display-name changes and analyzer switches (D-020) |
| `src/watify/seed.py` | development seed data, see [Seed data](#seed-data) |
| `src/watify/app_release.py` | the Android release manifest `app/android/latest.json` that `GET /app/android` reads (D-096); `python -m watify.app_release seed <file>` writes a stand-in release to a local S3 (refuses R2 and production) |
| `src/watify/export_openapi.py` | writes `openapi.json` |
| `tests/` | pytest tests |
| `Dockerfile.api` | API image (uvicorn) |
| `Dockerfile.worker` | worker image (queue consumer, ffmpeg, analyzer) |
| `openapi.json` | the exported API contract; the web and Android clients are generated from it, never hand-edited |

## Native commands

Python 3.14 and [uv](https://docs.astral.sh/uv/). uv installs the pinned Python by itself.

```sh
uv sync                                   # create .venv with dev tools
uv run pytest                             # tests
uv run ruff check . && uv run ruff format --check .
uv run pyright                            # types (strict)
uv run python -m watify.export_openapi    # rewrite openapi.json after any API change
uv run python -m watify.export_openapi --check   # fails if openapi.json is stale
```

Run the API locally (needs a Postgres for `/readyz`; `/healthz` works without one):

```sh
uv run uvicorn --factory watify.api:create_app --reload
```

Run the worker: `uv run python -m watify.worker` (needs a migrated database, and ffmpeg on PATH to process uploads). Tests that need ffmpeg live in `tests/integration/test_transcode.py` and skip without it locally; CI installs it.

On Windows without `--reload`, add `--loop asyncio:SelectorEventLoop`: psycopg's async driver cannot use Windows' default event loop. Set `LOG_FORMAT=console` for readable logs.

Tests that need a real database run only when `TEST_DATABASE_URL` is set (Postgres 18 with pgvector; the user must be allowed to create databases, because the migration tests work in scratch databases they create and drop).

## Migrations

Alembic, against `DATABASE_URL` (D-014, D-033). The schema is described in [docs/architecture/data-model.md](../docs/architecture/data-model.md), and a test compares that file with the migrated database, so update it in the same change.

```sh
uv run alembic upgrade head          # apply every migration
uv run alembic downgrade -1          # undo the last one (never in production)
uv run alembic revision --rev-id 0002 -m "add something"   # new, empty migration
uv run alembic upgrade head --sql    # print the SQL without a database
```

- Write migrations by hand; autogenerate refuses to run until ORM models describe the schema.
- Expand, then contract: the previous release must keep working on the new schema. Add columns nullable or with a default, backfill, switch reads, and drop the old column in a later release. Check constraints change with `ADD CONSTRAINT ... NOT VALID` then `VALIDATE CONSTRAINT`.
- CI runs `upgrade head`, `downgrade base`, `upgrade head` on a fresh Postgres on every push.

The project-wide commands run through Docker; see the root [README](../README.md).

## API conventions

- **Errors** are RFC 9457 `application/problem+json` with `type`, `title`, `status`, `detail`, `instance` and a `request_id`; validation errors (422) add `errors`. Raise `ProblemError(status, detail, ...)` from any handler. The `Problem` schema is in `openapi.json`; document error responses with `responses=problem_responses(...)`.
- **Every response** carries `X-Request-ID` (an incoming safe one is reused) and `X-Release` (`RELEASE_SHA`). Every log line of a request carries the same `request_id`; query strings are never logged.
- **Lists that can grow** use keyset pagination: `PageParams` dependency, `keyset_after(...)`, `build_page(...)` returning `Page[T]` with `items` and `next_cursor`.
- **Health:** `/healthz` touches nothing; `/readyz` runs `SELECT 1` within `READINESS_TIMEOUT_SECONDS` and answers 503 otherwise.

## Seed data

`uv run python -m watify.seed` (against `DATABASE_URL`: a Neon dev branch locally, the Postgres service in CI) inserts, idempotently (fixed UUIDv5 ids, `ON CONFLICT DO NOTHING`):

- users `admin`, `uploader1`, `uploader2`, `listener1`, `listener2` (`<key>@example.com`; `admin` has role `admin`). They have no password and cannot log in, unless `--password P` or `SEED_PASSWORD` is given: then they get that password (checked against the password rules, hashed like a registration), a verified email and the current terms, so a developer can sign in as them ([local dev](../docs/operations/local-dev.md#5-seed-data-you-can-sign-in-with)). A database seeded before, with `@seed.watify.test` addresses, is moved to the new ones on that run;
- five published tracks with analysis rows (BPM 128, 120, 90, 174, 120; genres Electronic, Hip Hop, Rock), `track_stats`, follows, likes, one playlist (`listener1`) and listen events.

Every seeded track gets a synthetic 1280-d embedding (clustered: cluster centre, uploader offset and noise), written with the same `model_version` as its analysis row, the active analyzer version (`ACTIVE_ANALYZER_VERSION`), so more like this reads them (D-050).

`--tracks N` also inserts N bulk tracks (benchmarks, #22 and #24); their 200 bulk uploaders (`bulk<k>@bulk.watify.test`) own blocks of 20 consecutive tracks. The command refuses to run when `ENVIRONMENT=production` or `NEON_BRANCH` is `main` or `production`; `--force` overrides.

Audio fixtures: `uv run python -m tests.fixtures.generate` writes click tracks at 90, 120, 128 and 174 BPM, sine and noise clips and a 20-minute file to `tests/fixtures/generated/` (git-ignored). Licences: `tests/fixtures/LICENSES.md`.
