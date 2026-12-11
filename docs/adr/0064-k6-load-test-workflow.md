# D-064. The k6 load test runs in a manual workflow on the API started in the job

- Status: accepted
- Date: 2026-12-11
- Decided by: the owner's go-ahead (2026-12-11) on the main agent's recommendation
- Log: [decisions log](../decisions-log.md)

## Context

D-026 says "Load: k6 (Docker image) before the VPS move and before launch", and `docs/testing/strategy.md` placed it on the compose stack. Since then D-031 and D-056 made Docker optional on developer machines, and issue #44 asks for a manual workflow that runs k6 against the API started in the job. The numbers also have to mean something: seeded users have no password, seeded tracks have no stream file, and the production rate limits (10 registrations per hour per address, 20 uploads per day per user) would turn a 50-user test into a wall of 429s.

## Decision

- **Where.** `.github/workflows/load.yml`, `workflow_dispatch` only, with no URL input. It starts the API in the job on a local Postgres (`pgvector/pgvector:pg18`) and SeaweedFS, as `web-e2e` in `ci.yml` does, seeds 10,000 tracks and runs no worker. A run cannot reach production, which keeps the rule "never against production without the owner's yes" true by design. It is not in `ci.yml` or the `ci-gate` (D-057).
- **How.** k6 is installed with `grafana/setup-k6-action` (pinned by commit SHA, k6 version fixed, 2.4.0) and run as a binary, not as the `grafana/k6` Docker image. The scripts are in `infra/k6/`; `prepare.py` registers 20 users through the console mailer's log (each with its own `X-Client-IP` behind `PROXY_SHARED_SECRET`) and gives 500 seeded tracks a `stream` file row. The job raises `REGISTER_PER_IP_PER_HOUR` and `UPLOAD_DAILY_QUOTA`, so any 429 is a finding (threshold: zero).
- **What.** Browse, search, stream URL and upload (up to `POST /tracks/{id}/complete`), about 50 virtual users. Thresholds: p95 under 300 ms on the API's JSON endpoints, `http_req_failed` under 1 percent, no 429. The PUT to storage has none.
- **Results.** Recorded by hand in `docs/testing/load-results.md` after a dispatched run, with the runner type, so they are not compared with Fly or Neon numbers.

## Reason

A workflow job needs no Docker image beyond the services it already uses, runs the same on every machine and costs about 5 to 8 billed minutes only when someone starts it. Starting the API in the job is the only way to make a production run impossible rather than merely discouraged.

## Alternatives considered

- **The `grafana/k6` Docker image on the compose stack (D-026 as written):** needs Docker on the machine that runs it, against D-031 and D-056.
- **A run against a Neon dev branch or the hosted API:** measures the deployed setup but needs a URL and a secret, and a run against the wrong one loads production. Add it later if the owner asks.
- **Adding the job to `ci.yml`:** every push would bill the minutes (D-057).

## Consequences

- p95 on a shared 2-vCPU runner with a local Postgres measures the code, not Neon's free compute; the results file says so.
- Amends D-026 for the load row only; the rest of D-026 and its D-031 amendment stand.

## Sources

- [issue #44](https://github.com/Gemmon/Watify/issues/44) (here #47)
- <https://github.com/grafana/setup-k6-action>
