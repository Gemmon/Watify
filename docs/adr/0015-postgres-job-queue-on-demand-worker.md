# D-015. Job queue in Postgres, worker woken on demand

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)
- Amended: 2026-12-03 (PR #54 review): the worker closes the shutdown race (stops accepting wakes, re-checks the queue, exits only if empty), the API retries the wake, and the Fly worker runs with auto_stop_machines off.

## Context

D-006 rules out Redis on the free tier (Upstash command limits) and an always-on worker (Neon compute-hours). Research covered Celery, Taskiq and BullMQ, all broker-based; Postgres-backed queues were not researched in depth.

## Decision

Jobs live in PostgreSQL. Use Procrastinate (PostgreSQL task queue for Python with retries, locks and periodic tasks) if the spike confirms its licence, maintenance and behaviour on Neon; otherwise a small own `jobs` table using SELECT ... FOR UPDATE SKIP LOCKED. The worker exposes `POST /wake`; the API calls `WORKER_WAKE_URL` after enqueueing; the worker drains the queue and, once idle for `WORKER_EXIT_WHEN_IDLE_SECONDS` (unset on the VPS, where it stays on), stops accepting wakes (answers 503), re-checks the queue and exits only if it is empty; the API retries the wake with backoff on a 503 or a connection error. On Fly the worker machine has `auto_stop_machines = "off"` and `auto_start_machines = true`, so the proxy never stops it mid-job and it stops only when the process exits. Every task is idempotent and retried with backoff; failures end in a `failed` state an admin can retry.

## Reason

No extra service, nothing to migrate, and the database can scale to zero between jobs on Neon Free.

## Alternatives considered

- Celery or Taskiq on Valkey/Redis (an extra service, Upstash limits)
- BullMQ (TypeScript-first)

## Consequences

- Fly autostart of a stopped worker machine through its private Flycast address is verified in the spike.
- Periodic jobs (recommendation refresh, cleanup) are enqueued by a scheduled GitHub Actions call to an authenticated API endpoint (`POST /internal/cron`, shared-secret header), which enqueues them and wakes the worker; the worker wake URL itself stays private.

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
- [results/ops-researcher.md](../../results/ops-researcher.md)
