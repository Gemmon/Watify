# D-028. Observability, budget checks and backups

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

Free tiers give no real database backups and fail quietly when limits are hit.

## Decision

Sentry SDKs in API, worker, web and Android with the Sentry Developer free plan (DSN is an env var, so GlitchTip can replace it when more seats are needed); structured JSON logs with a request id; `/healthz` and `/readyz`; a weekly GitHub Actions budget check that reports Neon storage and compute-hours, R2 storage and Fly usage against the D-006 thresholds; a nightly GitHub Actions job that runs pg_dump against Neon, encrypts the dump with age and stores it in R2 under `backups/` with 14-day retention; a documented restore drill once a month.

## Reason

Errors and limits become visible before users notice; backups exist on a $0 setup; everything is portable to the VPS.

## Alternatives considered

- Grafana Cloud free for logs and metrics (can be added later)
- Provider snapshots only (none on Neon Free)

## Consequences

- About 60 Actions minutes/month for backups.

## Sources

- [results/ops-researcher.md](../../results/ops-researcher.md)
- <https://sentry.io/pricing/>
- <https://pgbackrest.org/>
