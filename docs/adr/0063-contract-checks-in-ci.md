# D-063. API contract checks in CI: Schemathesis inside `web-e2e`, oasdiff inside `prepare`

- Status: accepted
- Date: 2026-12-11
- Decided by: the owner's go-ahead (2026-12-11) on the main agent's recommendation
- Log: [decisions log](../decisions-log.md)

## Context

NFR-014 asks for zero 5xx and no stack trace in error bodies; NFR-037 asks that a change which removes a response field fails a check (#41). D-026 named Schemathesis and oasdiff but not where they run. Every job bills at least a minute (D-057), there is no `pull_request` trigger (D-040), and the API container is built only in `images`, which is path-filtered. The job `web-e2e` already has the native API on port 8000 with Postgres, SeaweedFS and the worker.

## Decision

- **Schemathesis runs as steps of `web-e2e`**, after Playwright, against the native API, with the committed `backend/openapi.json` as the schema (equal to the served one while the drift check passes). No new job, so it bills about 2 to 3 minutes and no extra job minute. It runs wherever `web-e2e` runs (web or backend changed, and on `main`).
- **Pinned through `uvx`** (`schemathesis@4.35.3`), no lockfile change. Fixed seed 41, 50 examples per operation, phases examples, coverage, fuzzing and stateful, check `not_a_server_error` (zero 5xx).
- **Authenticated user:** `infra/contract/make_user.py` registers, verifies through the console mailer link in the API's JSON log (as `web/e2e/helpers.ts` does) and logs in. The token goes to the job env as a masked `CONTRACT_TOKEN`; it is never printed or committed.
- **Left out** (they end the session or account, change credentials, or are guarded; integration tests cover them): `logout`, `deleteMe`, `changePassword`, `changeEmail`, `refreshTokens`, `runCron` and the `admin` tag.
- **OpenAPI links** for `createTrack`, `createPlaylist` and `createComment` (added in `watify.api`, `_add_links`) feed the created id to the operations behind it, so the stateful phase gets past 404 for random ids. The generated web client does not change.
- **oasdiff runs as a step of `prepare`** (release v1.43.0, SHA-256 checked), only when `backend/openapi.json` differs from `origin/main` and not on `main`, failing on `ERR` only. A removed required response property, a removed operation and a new required request field are `ERR`; `WARN` (for example an optional property removed) does not fail. A removal that is intended goes through the ADR route: the owner decides, and the change lands with a note in the pull request; there is no override switch for the MVP.
- A database `DataError` (for example a NUL character in text) now answers 422 problem+json, not 500; the first contract run found it.

## Reason

Steps in a job that is already up cost seconds; a job would cost a minute plus setup. A pinned tool run without a lockfile keeps `uv.lock` and the image scans unchanged. Comparing the pushed branch with `origin/main` gives the pull request check without a `pull_request` trigger.

## Alternatives considered

- **A step in `images` against the API container:** runs only on image changes and on `main`, so most backend pushes would skip it.
- **A separate `contract` job:** one more billed job and a second API setup.
- **Schemathesis as a dev dependency in `uv.lock`:** changes the lockfile and triggers `images` and the scans for a test tool.
- **oasdiff on `WARN` too:** fails on additive but noisy changes.

## Consequences

- `web-e2e` takes about 2 to 3 minutes longer; measure it in [ci-minutes](../operations/ci-minutes.md) once it runs.
- A new operation that must not be fuzzed (destructive, or guarded by a secret) has to be added to the exclude list in `ci.yml`.
- Registration, verification and login of the contract user count against the per-IP rate limits of the API in the job; Playwright uses most of the 20 verifications per hour, so the step must stay one user.
