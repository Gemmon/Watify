receipt: sha256 44d3a230d52c2b4a202097bd6385b4620a6d88b2a77a1cd5c8e5d1c378968e17

# Issue #44 (original #41): API contract tests, ready-to-work report

## Summary
- Nothing for this issue exists yet: no Schemathesis, no oasdiff, no contract step in `ci.yml`. Only the OpenAPI export and the drift check are in place.
- The four dependencies (#12, #17, #43, #48) are CLOSED (`gh issue view`), so the issue can start.
- Best fit for the minute budget (D-057): no new job. Add the Schemathesis run as steps of the existing `web-e2e` job (API, Postgres, SeaweedFS and worker already up there, after Playwright), and the oasdiff check as a step of `prepare`, run only when `backend/openapi.json` differs from main.
- Biggest design points: there is no `pull_request` trigger (D-040), so "PR vs main" means "pushed branch vs `origin/main`"; Schemathesis will hit destructive endpoints (delete account, logout, admin) and the in-memory rate limiter (429s are not 5xx but add noise); the test user must be created and verified through the console mailer log.
- "API container" in the issue does not match the CI shape: the API runs natively in `web-e2e`; the container is only built in `images`, which is path-filtered (D-057). Needs an owner decision (see open questions).
- Add Schemathesis as a dev dependency (or `uvx`), plus a short ADR and decisions-log row for the contract-check shape.

Worker: claude-sonnet-5-5 · medium

## Already in the repo
- Stable OpenAPI export, `--check` mode: `backend/src/watify/export_openapi.py:20-45`; the file `backend/openapi.json` (about 238 KB).
- CI drift check step "OpenAPI is up to date": `.github/workflows/ci.yml` (job `backend`, step runs `uv run python -m watify.export_openapi --check`).
- `web-e2e` job already starts Postgres 18, SeaweedFS, ffmpeg, the worker, migrations, bucket, and the API on port 8000 with `MAIL_BACKEND=console`, `LOG_FORMAT=json`, `REGISTER_PER_IP_PER_HOUR=1000`, logs to `api.log`: `.github/workflows/ci.yml` (job `web-e2e`, steps "Install API and worker", "Start the worker", "Start the API"). It runs only when web or backend changed (`e2e_changed` in "Decide what runs").
- Console-mailer verification-link extraction pattern (`/verify-email?token=` read from the JSON log): `web/e2e/helpers.ts:69-71`.
- Verified-merge logic reads job and step names (`"Integration tests"`, `"Benchmarks"`, job names `web`, `web-e2e`, `images`, `"Scan "` steps): `.github/workflows/ci.yml` (step "Verified merge"); a new step inside `web-e2e` is covered by `passed("web-e2e")`.
- `prepare` does `fetch-depth: 0`, so `origin/main` is available for an oasdiff comparison: `.github/workflows/ci.yml` (job `prepare`, checkout).
- Contract is documented as intended: `docs/api/overview.md:93` (oasdiff fails on a removed response field, #41), `docs/testing/strategy.md:16,50,171-176` (Schemathesis MIT; open question whether it fits every backend PR, "#45 measures it"), `docs/requirements/non-functional.md:35` (NFR-014: zero 5xx, no stack trace in error bodies) and `:88` (NFR-037: PR removing a response field fails oasdiff), `plan.md:190`.
- Problem+json errors, `Problem` schema in components, `problem_responses(...)` per route: `backend/src/watify/api/__init__.py:107-121`, e.g. `backend/src/watify/api/routers/auth.py:201,231,249`.
- Operation ids on routes (useful for OpenAPI links): `backend/src/watify/api/routers/uploads.py:93-100,143-152` (`createTrack`, `completeTrackUpload`), `auth.py:249-252` (`login`).
- In-memory rate limiter: `backend/src/watify/api/__init__.py:90`; limits in `backend/src/watify/accounts/ratelimit.py` (used at `auth.py:212-213,240,261-262,286,333-334,356`); `register_per_ip_per_hour` default 10, `backend/src/watify/settings.py:58`.
- Cron endpoint guarded by `X-Cron-Secret`, 401 otherwise: `backend/src/watify/api/routers/internal.py:23-52`.
- Dependency status, all CLOSED on chrapson551/Watify: #12, #17, #43, #48; #44 OPEN.

## Gaps against Done when
- "A CI job runs Schemathesis against the API container from `backend/openapi.json`": missing. No Schemathesis anywhere in `ci.yml` or `backend/pyproject.toml` (dev group, `pyproject.toml:30-36`). Also the schema must be the committed file, not `/openapi.json` served live, to match the wording (both are equal when the drift check passes).
- "with zero 5xx responses": missing, and unknown today. Needs a first run to find real 5xx (for example `GET /readyz` returns 503 by design when a dependency is down; `login`/`refresh` declare 503, `auth.py:249,274`). Must decide how those count; with healthy services they should not fire.
- "the oasdiff check fails a test PR that removes a response field": missing. No oasdiff tool, step or proof. A proof branch (removing a response field, openapi.json regenerated so the drift check passes) is required by Done when.
- Issue "What to change" extras: "authenticated test user" missing; "OpenAPI links for the track lifecycle" missing (no `links` in `backend/openapi.json`; grep found none).

## Stale or conflicting parts of the issue
- "Depends on: #12, #17, #43, #48": numbers are shifted by 3 against `docs/plan/issues.md:795` (`#9, #14, #40, #45`); all are closed, so no action. Source numbering in docs says #41.
- "against the API container": CI no longer builds the API image on backend pushes. The `images` job runs only on Dockerfile, lock or compose changes and on main (D-057, `.github/workflows/ci.yml` job `images`). The API under test in CI is a native `uvicorn` in `web-e2e`. Pointing at the container would add a job or couple the check to `images`.
- "GitHub Action against the API started in CI" and "PR's openapi.json with main's": CI has no `pull_request` trigger (D-040, `docs/adr/0040-ci-trigger-and-gate-rules.md`); the action's documented PR flow (`github.base_ref`, `pull-requests: write` PR comments) does not apply. Use push events and `origin/main`.
- Minute cost: `docs/testing/strategy.md:176` left open whether Schemathesis fits every backend push; D-057 (`docs/adr/0057-ci-minutes-and-verified-merges.md`) says every job bills at least a minute, so a new job is the expensive option.
- Compose (D-056) is optional; `docker compose` in CI exists only inside `images`. Not a basis for the contract job.
- Tools: Schemathesis docs show the action `schemathesis/action@v3` and `uvx schemathesis run`; oasdiff docs show `oasdiff/oasdiff-action/breaking@v0` with `base`/`revision` git refs. Repo actions are pinned by commit SHA (see every `uses:` in `ci.yml`), so any action must be pinned the same way.

## Risks
- Destructive calls: generated requests reach delete-account, logout, admin and moderation endpoints, and could delete the test user or lock the DB state. Mitigate by excluding or ordering those operations (`--exclude-path`/`--exclude-operation-id`, or `--include-tag`), running after Playwright, and re-authenticating.
- Rate limiter: login/register/verify/refresh/forgot/reset limits per IP and per email (`ratelimit.py`) will return 429 quickly; Schemathesis treats a 429 as a valid response, but it hides real coverage. Raise limits through env for the run (as `REGISTER_PER_IP_PER_HOUR` already is) or exclude `/auth`.
- Upload endpoints need presigned PUT to SeaweedFS to complete the lifecycle; links alone only chain createTrack to completeTrackUpload and get 409 until a file is uploaded. A realistic lifecycle needs a setup script or accepting 409.
- 5xx found on first run may be genuine bugs in other issues' code: expect to fix or triage; the issue "zero 5xx" gate can then block unrelated pushes.
- `ci.yml` edits run every part (filters include `ci.yml`), so the proof run is a full run (about 20 to 23 billed minutes, `docs/operations/ci-minutes.md`). Batch all edits into few pushes.
- Verified-merge skip: a step added to `web-e2e` is skipped on verified merges (job `web-e2e` passed); an oasdiff step in `prepare` is skipped too if tied to the scan steps; make it independent (it compares with main, so a stale base after another merge matters little).
- oasdiff on `main` itself: comparing main with main is empty; compare `HEAD^1` for direct pushes or skip on main.
- Python 3.14 (`pyproject.toml:5`): confirm the Schemathesis release installs on it (unconfirmed: not checked on PyPI).
- NFR-014 also asks that no error body contains a stack trace; Schemathesis has no built-in check for that, so add a custom check or a test.

## Proposed steps
1. Decide the shape (see open questions); this plan assumes steps inside `web-e2e` and `prepare`, no new job.
2. `backend/pyproject.toml`: add `schemathesis` to the `dev` group and run `uv lock` (or call it with `uvx` pinned in the workflow, which avoids lock/Trivy churn). Update `backend/uv.lock`; note `uv.lock` is in the `images` filter, so the push will also run `images`.
3. Create `backend/contract/` (or `backend/tests/contract/`) with:
   - a small script (Python, run with `uv run`) that registers a user (`POST /auth/register` with the current `terms_version` from `GET /auth/terms`), reads the verification link from `$API_LOG_FILE` (same approach as `web/e2e/helpers.ts:69`), calls `POST /auth/verify-email`, logs in and prints the access token to a file/env for the next step (never commit it);
   - `schemathesis.toml` with headers `Authorization: Bearer ${CONTRACT_TOKEN}`, checks including `not_a_server_error`, exclusions for destructive operations, a request budget (`--max-examples`) sized for about 2 to 3 minutes, and a fixed seed for reproducibility.
4. OpenAPI links: add `links` for the track lifecycle (`createTrack` -> `completeTrackUpload`/`getTrack`/`deleteTrack`) either in the FastAPI `responses` of `backend/src/watify/api/routers/uploads.py` and `tracks.py` (changes `openapi.json`, so run `uv run python -m watify.export_openapi`, then regenerate the web client with `corepack pnpm gen:api`; the web job checks it with `pnpm check:api`) or through the Schemathesis config. Prefer the first only if the generated clients stay unchanged apart from `links`; check the diff.
5. `.github/workflows/ci.yml`, job `web-e2e`: after "Playwright", add steps "Contract: create the test user", "Contract: Schemathesis (zero 5xx)" running `uvx schemathesis run backend/openapi.json --url http://localhost:8000 ...`, extend the failure log step to show the contract report. Keep the job name `web-e2e` (the verified-merge reader depends on it).
6. `.github/workflows/ci.yml`, job `prepare`: add a step "Scan oasdiff" or "Contract: breaking changes" that runs only when `git diff --quiet origin/main -- backend/openapi.json` fails (not on main), installs a pinned oasdiff release binary (or uses the pinned `oasdiff/oasdiff-action/breaking` by commit SHA) with `base: origin/main:backend/openapi.json`, `revision: HEAD:backend/openapi.json`, `fail-on: ERR`, `if: !cancelled()`. If the step name starts with "Scan " it joins the verified-merge `passed-scans` logic automatically; either keep that prefix or name it differently on purpose.
7. `ci-gate` already needs `prepare` and `web-e2e`; no change needed. Update the `ci.yml` header comment.
8. Prove oasdiff: push a throwaway branch that removes one response field and regenerates `openapi.json`; show `prepare` red and `ci-gate` red; delete the branch; record the run id in `docs/operations/ci-minutes.md`. Prove Schemathesis: a first full green run with zero 5xx; record minutes.
9. Fix any real 5xx the first runs show (backend routers/tests), with a regression test under `backend/tests/integration/`.
10. Docs: `docs/testing/strategy.md` (answer open question 2 with the measured minutes), `docs/operations/ci-cd.md` (what runs and where), `docs/operations/ci-minutes.md` (measurement), `docs/api/overview.md:93` (how to rely on it, and the lag-for-old-clients note stays open). New ADR `docs/adr/0062-contract-checks-in-ci.md` and a D-0xx row in `docs/decisions-log.md` (amends D-026): where Schemathesis runs, why no new job, how oasdiff compares without a PR trigger.
11. Migrations: none.

## Checks the worker runs
- `cd backend && uv run pytest`
- `cd backend && uv run ruff check . && uv run ruff format --check .`
- `cd backend && uv run pyright`
- `cd backend && uv run python -m watify.export_openapi` (after any API change, e.g. links), and `--check`
- `cd web && corepack pnpm install && corepack pnpm lint && corepack pnpm typecheck && corepack pnpm build` (if `openapi.json` changed: `corepack pnpm gen:api`, `corepack pnpm check:api`)
- Run the Schemathesis step locally against `uv run uvicorn --factory watify.api:create_app --reload` on a Neon dev branch (`docs/operations/local-dev.md`) before pushing.
- `uvx pre-commit run --all-files` (after `corepack pnpm --dir web install`; `SKIP=pretty-format-kotlin` without a JDK)
- Push as few times as practical (D-057): each push touching `ci.yml` is a full run of about 20+ billed minutes.

## Open questions for the owner
1. Is "the API container" required literally? Recommended: no, run Schemathesis against the native API inside `web-e2e` (cheapest, no new job). Alternative: a step in `images` against `watify-api:compose`, which runs only on image changes and main, so contract checks would miss most backend pushes.
2. Run on every backend/web push, or only on main (`docs/testing/strategy.md:176`)? Recommended: every push where `web-e2e` runs (about 2 to 3 extra minutes, no extra job).
3. Which operations may Schemathesis hit: skip delete-account, admin, logout and the cron secret endpoint? Recommended: yes, skip them and cover them with existing integration tests.
4. oasdiff severity: fail on `ERR` only (removed response field is ERR) or also on `WARN`? Recommended: `ERR`.
5. Is a removed field allowed with a notice (docs say "no breaking change without notice", `docs/testing/strategy.md:16`)? Needs a defined override (for example a label or a marker file) or none for the MVP.
6. Pin Schemathesis through `uv.lock` (dev dependency) or `uvx` with a fixed version? Recommended: `uvx` pin to avoid a lockfile and Trivy/`images` side effects.

## Sources
Files read (all under /home/kchrapowicz/repo/Watify):
- `briefs/issue-44-scout.md`, `AGENTS.md` (via the task context)
- `.github/workflows/ci.yml` (whole)
- `docs/decisions-log.md` (D-026, D-056, D-057 rows), `docs/adr/0026-test-strategy-docker.md`, `docs/adr/0057-ci-minutes-and-verified-merges.md`, `docs/adr/0040-ci-trigger-and-gate-rules.md`, `docs/adr/0044-security-scanning.md` (head)
- `docs/plan/issues.md` (lines 52, 785-805), `plan.md` (grep), `docs/testing/strategy.md`, `docs/api/overview.md`, `docs/requirements/non-functional.md` (grep), `docs/operations/ci-minutes.md`, `docs/operations/ci-cd.md`
- `backend/pyproject.toml`, `backend/Dockerfile.api`, `compose.yaml`, `backend/src/watify/export_openapi.py`, `backend/src/watify/api/__init__.py`, `backend/src/watify/api/routers/{auth,uploads,tracks,internal,admin,health}.py` (route and response declarations), `backend/src/watify/settings.py` (grep), `backend/src/watify/seed.py` (grep), `backend/openapi.json` (grep), `web/e2e/helpers.ts` (grep)
- GitHub issues via `gh issue view` (read-only): #12, #17, #43, #44, #48 on chrapson551/Watify.

Web pages (seen 2026-12-11):
- https://schemathesis.readthedocs.io/en/stable/guides/cicd/ · action `schemathesis/action@v3`, inputs `schema`, `authorization`, `args`, `wait-for-schema`, `uvx schemathesis run`, header config; did not confirm `--checks not_a_server_error` or links/stateful flags (unconfirmed; check the CLI reference) and did not confirm Python 3.14 support.
- https://github.com/oasdiff/oasdiff-action · `oasdiff/oasdiff-action/breaking@v0`, inputs `base`, `revision`, `fail-on` (ERR/WARN); git-ref comparison with a fetched base branch; whether a removed response property is classed ERR was not stated on the page (unconfirmed; check oasdiff's breaking-changes docs, or prove it with the throwaway branch required by Done when).
