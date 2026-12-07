# D-056. Docker Compose as an optional local setup

- Status: proposed
- Date: 2026-12-07
- Decided by: user's request in issue #91 (2026-12-07), on the worker's proposal; waits for the user's review. Amends D-031, which stays accepted.
- Log: [decisions log](../decisions-log.md)

## Context

D-031 made native commands the way to work and kept Docker off developer machines; D-030 (docker compose for everything) was superseded by it. Some people still want the whole app running with one command, without installing Postgres with pgvector, SeaweedFS, ffmpeg and the Essentia models by hand, and the VPS move (#52) will need a compose file for the same services. Compose files that nothing runs go stale, so a setup like this needs a check in CI.

## Decision

- **Optional.** `docker compose up --build --wait` from the repo root starts Postgres 18 with pgvector, SeaweedFS (S3 API, bucket created by a one-shot service), the API (migrations applied at start, reload on code change), the worker (`backend/Dockerfile.worker`, so ffmpeg, Essentia and the pinned models are included) and the Vite dev server with the `/api` proxy pointed at the API. The README documents the native commands first and a short "With Docker" section after them; nobody is required to have Docker, and the native commands, hooks and CI keep working unchanged.
- **Files.** `compose.yaml` is the shared base (services, images, health checks, wiring; no source mounts, no published ports, no web server). `compose.override.yaml` is read next to it automatically and holds the development parts (ports on 127.0.0.1, source mounts, reload, the web service, a `tests` service under the `test` profile). #52's `compose.prod.yaml` extends the base with `-f compose.yaml -f compose.prod.yaml`, which skips the override.
- **Config.** `.env.compose` is committed and holds placeholders only (fake S3 keys, `MAIL_BACKEND=console`, a dev-only JWT key). Ports are set with `API_PORT`, `WEB_PORT`, `POSTGRES_PORT` and `S3_PORT` so the stack can run next to a native setup.
- **Storage address.** Upload URLs are signed with `R2_ENDPOINT` and used by the browser, so one host must work for the browser and the containers: `storage.localhost` (loopback in browsers) is a network alias of the `seaweedfs` service, and the S3 port is the same inside and outside.
- **Seed and tests.** `docker compose exec api python -m watify.seed` seeds data. `docker compose run --rm tests` runs the backend tests against the stack's Postgres and SeaweedFS (each database test makes its own scratch database); tests that need ffmpeg or Essentia skip there and run in CI.
- **CI.** Job `compose` in `ci.yml` runs only when compose files, `.env.compose`, `infra/compose/`, the Dockerfiles, `backend/uv.lock`, `web/pnpm-lock.yaml` or `ci.yml` change, and on `main`; a skipped job counts as a pass in `ci-gate` (D-040). It builds both images with the layer cache of the `images` job, runs `docker compose up --wait`, seeds, then `infra/compose/smoke.py` signs up through the console mailer, uploads a generated fixture through the API and waits for `ready` with `analysis_status = done`; logs are printed on failure.

## Reason

One command gives a full, production-like stack (same images as Fly and the VPS) to anyone who has Docker, at the price of three small files, and the base/override split lets #52 reuse the services instead of copying them. Keeping it optional keeps D-031's point: nobody needs Docker, and the checks that need it run in CI. A path-filtered job keeps the cost of the check small while still catching a stale file within one push that touches it.

## Alternatives considered

- Make Compose the default again (back to D-030): needs Docker Desktop on every machine, which D-031 rejected.
- A single `compose.yaml` with profiles for dev and prod: the dev parts would sit in the file the VPS uses.
- No CI check: the compose files would drift unnoticed from the Dockerfiles and the settings.
- Run the compose check on every push: about the cost of the `images` and `web-e2e` jobs again, against a small monthly Actions budget (D-007).
