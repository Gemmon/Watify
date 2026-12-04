# D-035. How the Procrastinate queue and the on-demand worker are built

- Status: accepted
- Date: 2026-12-03
- Decided by: user at review (2026-12-04), on the proposal of the worker for #5 (claude-code), within D-015
- Log: [decisions log](../decisions-log.md)

## Context

D-015 puts the job queue in PostgreSQL and lets spike #3 choose between Procrastinate and an own `jobs` table. The spike confirmed Procrastinate 3.12 on PostgreSQL 18.7 ([spike 001 § 5](../spikes/001-free-tier.md#5-procrastinate)), so #5 builds on it. D-015 and plan.md § 2 leave open how Procrastinate's schema gets into Alembic, how a job joins the caller's transaction, what the retry policy is, how long an idle worker waits for a retry scheduled later, how jobs of a dead worker come back, and what `POST /internal/cron` looks like.

## Decision

- **Schema.** Migration `0003_procrastinate_queue` drops the baseline's unused `jobs` table and runs a copy of Procrastinate 3.12.0's `schema.sql`, kept unchanged in `backend/src/watify/migrations/sql/`. Its downgrade drops Procrastinate's tables, functions and types and recreates `jobs`. `procrastinate` is pinned to `>=3.12,<3.13`; a test fails when the installed Procrastinate ships a different schema, and that upgrade then needs a Watify migration that runs Procrastinate's new SQL migration files.
- **Enqueue.** `watify.queue.enqueue(session, kind, payload, idempotency_key=...)` defers the job on the SQLAlchemy session's own psycopg connection, inside a savepoint, so the job commits or rolls back with the caller's work. The idempotency key becomes Procrastinate's `queueing_lock` (`<kind>:<key>`): while one such job waits in `todo`, a second is not added. `enqueue_and_wake` registers an `after_commit` hook on the session that posts `{WORKER_WAKE_URL}/wake` in the background, at most once per commit; the API's sessionmaker carries the wake URL in `session.info`.
- **Tasks.** `@queue.task("<kind>")` registers an async task under an explicit, stable name, on queue `default`, with the job context first; `queue.resources(context)` gives it the settings and a database session. The search reindex helpers are the jobs `search.reindex_owner_tracks` and `search.reindex_all_tracks`, which read `ACTIVE_ANALYZER_VERSION`.
- **Retries.** `queue.Backoff`: `retries` counts retries (default 3, so up to 4 runs), delay `min(300 s, base * 2^n)` with ±20 % jitter (default base 5 s); after the last retry the job is `failed` and stays in the table for an admin to retry.
- **Worker.** `python -m watify.worker` runs Procrastinate's worker (concurrency 1, LISTEN/NOTIFY on `DATABASE_URL_UNPOOLED`, else `DATABASE_URL`, plus a 5 s poll) and a uvicorn server for `POST /wake` and `GET /healthz` on `WORKER_PORT` (8080). With `WORKER_EXIT_WHEN_IDLE_SECONDS` set it exits when no job ran and no wake came for that long and the queue holds no `todo` job due within 10 minutes and no `doing` job of another worker. It then answers `/wake` with 503, checks the queue once more, and exits only if it is still empty; otherwise it reopens. Jobs scheduled more than 10 minutes ahead wait for the next wake or cron.
- **Dead workers.** At start and every 30 s the worker sends `doing` jobs of a worker without a heartbeat for 30 s back to `todo` (Procrastinate's stalled-job query); such a run counts as an attempt.
- **Wake from the API.** A 2 s timeout, then up to 3 retries after 0.5, 1 and 2 s on a 503 or a connection error; any other answer or running out of retries leaves the job for the next wake or cron.
- **Cron.** `POST /internal/cron` with the header `X-Cron-Secret` (CRON_SHARED_SECRET, constant-time compare; unset refuses every call) enqueues each entry of `queue.PERIODIC_JOBS` with the idempotency key `cron`, commits, wakes the worker and answers 202 with what it enqueued. The first periodic job deletes finished jobs (not `failed` ones) older than a week. Procrastinate's own periodic tasks are not used, because the worker is not always running.

## Reason

- The spike's verdict and its notes: `max_attempts` counts retries, an exit-when-idle worker must count `todo` jobs scheduled for later, and LISTEN/NOTIFY needs Neon's direct connection.
- A copied schema makes migration 0003 do the same thing forever, whatever Procrastinate version is installed later; Procrastinate's own Alembic branch replays all its history since 0.x and cannot be downgraded, which the round-trip test needs.
- Deferring on the caller's connection gives "the job exists if and only if the work committed" without a second connection or an outbox.
- Jitter keeps retries of many jobs that failed together (a Neon resume, an R2 hiccup) from hitting the service at the same moment; a 300 s cap below the 10-minute stay-up horizon means a retry never waits for the cron.
- Retrying `doing` jobs of dead workers covers a machine that Fly stopped or that crashed mid-job; every task is idempotent, so a repeated run is safe.

## Alternatives considered

- Procrastinate's bundled Alembic revisions (`procrastinate.contrib.alembic`): a second migration branch, irreversible downgrades.
- Reading `schema.sql` from the installed package at migration time: the migration would change with the dependency.
- Procrastinate's `RetryStrategy`: no jitter.
- Keeping the worker up for every scheduled job however far ahead: one far-future job would keep a Fly machine running.
- Procrastinate's periodic tasks: they need a running worker.

## Consequences

- Upgrading Procrastinate beyond 3.12.0 is a deliberate step: a migration and a new vendored file, guarded by a test.
- Procrastinate's tables use its own conventions (`bigserial` ids, Postgres enums), which D-033 does not cover; `docs/architecture/data-model.md` documents them and its test checks them.
- Tasks must be idempotent and short enough for one CPU; a task that needs a longer retry delay than 5 minutes waits for the cron.
- The cron workflow (#49) calls `POST /internal/cron` with `X-Cron-Secret`; the admin view of `failed` jobs and its retry action (`job_manager.retry_job_by_id_async`) belong to the admin issues.

## Sources

- [Spike 001 § 5](../spikes/001-free-tier.md#5-procrastinate)
- [Procrastinate documentation](https://procrastinate.readthedocs.io/)
- [D-015](0015-postgres-job-queue-on-demand-worker.md), [D-033](0033-schema-conventions.md)
