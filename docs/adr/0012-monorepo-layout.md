# D-012. One monorepo with backend, web, android and infra folders

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

Three clients of one OpenAPI contract (API, web, Android) and one infra set change together in a small team.

## Decision

One repository with top-level folders `backend/` (FastAPI API + analysis worker, one Python project, two images), `web/` (React + Vite), `android/` (Gradle project), `infra/` (compose files, fly.toml files, Pages Functions, later Caddy and VPS scripts), `docs/`, `.github/workflows/`. The API's `openapi.json` is exported to `backend/openapi.json` and both clients generate from it.

## Reason

One pull request can change the API and both clients together; CI path filters keep runs cheap; one place for docs and decisions.

## Alternatives considered

- One repository per component (contract drift, more CI setup)

## Consequences

- CI uses path filters plus one always-running ci-gate job (D-027).

## Sources

- [results/ops-researcher.md](../../results/ops-researcher.md)
