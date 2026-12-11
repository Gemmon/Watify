receipt: sha256 b0e6f27268d492c5986b13c5ab10e957acc3d4df7386309db33055ec81deb4a8

# Ready-to-work report: issue #47 (original #44), Load test with k6

## Summary
- Nothing for k6 exists yet: no `infra/k6/`, no load workflow, no `docs/testing/load-results.md`. The docs only promise them (`docs/testing/strategy.md:23,57,75,112`).
- The dependencies (here #16, #28, #29) are closed. The API, search, browse, similar and stream endpoints are all there.
- Three things would turn a naive test into noise. (1) Seeded users have no password, so k6 cannot log in as them. (2) Seeded tracks have no `track_files` rows, so `GET /tracks/{id}/stream` answers 409 for every one. (3) The rate limits and the 20-per-day upload quota give 429s.
- Fixes: set `REGISTER_PER_IP_PER_HOUR` and `UPLOAD_DAILY_QUOTA` high in the job, set `PROXY_SHARED_SECRET` so a setup script can spread logins over fake client IPs, and insert `stream` file rows for the seeded tracks.
- The issue text says "stream-URL", which matches the code. `docs/testing/strategy.md` still says "stream redirect" and "Compose stack"; the issue says "API started in the job".
- Cost: one run is roughly 5 to 8 billed minutes (an estimate; no k6 run has been measured). It is manual only and must not touch `ci.yml` (D-057).
- The upload scenario should stop at `POST /tracks/{id}/complete`. Running the worker and the analyzer would measure Essentia, not the API.
Worker: claude-sonnet-5-5 · high

## Already in the repo
- Endpoints for the four scenarios, all at the API root with no prefix. `/api` is only the web proxy.
  - Browse: `GET /genres` (`backend/src/watify/api/routers/browse.py:69`), `GET /bpm-buckets` (`:104`), `GET /tracks` with genre, style, bpm and sort filters (`:138`).
  - Search: `GET /search` (`backend/src/watify/api/routers/search.py:41`).
  - Stream URL: `GET /tracks/{id}/stream` returns JSON with a presigned URL, not a redirect (`backend/src/watify/api/routers/tracks.py:221-250`). It answers 409 `stream-not-ready` if there is no `kind='stream'` row in `track_files` (`backend/src/watify/tracks/service.py:193-203`).
  - Upload: `POST /tracks` (`backend/src/watify/api/routers/uploads.py:93`), a PUT to the presigned URL, then `POST /tracks/{id}/complete` (`:143`). Complete does a HEAD and a sniff of the first 4096 bytes (`backend/src/watify/tracks/service.py:327-353`, `backend/src/watify/domain/tracks.py:145`), then enqueues `tracks.process_track`.
  - Also `GET /tracks/{id}/similar` (`backend/src/watify/api/routers/recs.py:44`), `/healthz` and `/readyz` (`backend/src/watify/api/routers/health.py:27,51`).
- Seed: `uv run python -m watify.seed --tracks 10000` (`backend/src/watify/seed.py:408-419`) gives 5 named users, 200 bulk users, 10,000 published tracks with analysis rows, search documents and embeddings (`seed.py:1-12,140,372`). It refuses to run when `ENVIRONMENT=production` (`seed.py:109`).
- The existing in-process benchmarks are a baseline to compare with. Search p95 was 73 ms over all requests and 102 ms worst scenario, against a 200 ms budget (`docs/architecture/search.md:52-75`; `backend/tests/integration/test_search_benchmark.py:1-45`). Similar has a 100 ms budget (`docs/testing/strategy.md:109`). These go through `TestClient`, not HTTP, and Neon adds a network hop per query (`docs/architecture/search.md:75`).
- Rate limits are in memory and per process (`backend/src/watify/accounts/ratelimit.py:1-9`).
  - Hard-coded constants: login 30 per 15 min per IP and 10 per 15 min per email, refresh 120 per 15 min per IP, verify 20 per hour per IP, register 3 per hour per email (`ratelimit.py:42-54`).
  - Configurable: `REGISTER_PER_IP_PER_HOUR` (default 10, `backend/src/watify/settings.py:58`) and `UPLOAD_DAILY_QUOTA` (default 20, `settings.py:84`).
  - The upload quota is a rolling 24 hours, checked per user in `create_draft` (`backend/src/watify/tracks/service.py:251-268`) and answered as 429 `upload-quota-exceeded` (`:471-480`).
  - The client IP is the socket peer unless `X-Proxy-Secret` equals `PROXY_SHARED_SECRET`, in which case `X-Client-IP` is trusted (`ratelimit.py:98-114`; `settings.py:55`).
- Access tokens live 15 minutes (`backend/src/watify/accounts/tokens.py:23`).
- Registering needs a `terms_version` from `GET /auth/terms`, and then verifying through a token. The console mailer writes the link as a JSON line to the API log. `infra/compose/smoke.py:99-140` and `web/e2e/helpers.ts:5,69-73` already do this, and `smoke.py:35-52` generates a WAV.
- A job that starts the API with Postgres, SeaweedFS (S3 on 8333) and uv is already written in `.github/workflows/ci.yml:354-438`. It sets `REGISTER_PER_IP_PER_HOUR: '1000'` for the browser tests (`ci.yml:429-430`) and ffmpeg is installed in the job (`:400-403`).
- `.github/workflows/cron.yml:12-18` is a `workflow_dispatch` workflow to copy the header style from.
- Decisions: D-026 (k6 before the VPS move and before launch; `docs/decisions-log.md:34`; `docs/adr/0026-test-strategy-docker.md:15`), D-057 (billed minutes; `decisions-log.md:64`).
- Budgets and measured minutes: `docs/operations/ci-minutes.md` shows a typical run costs 11 minutes and a full one costs 23. The monthly budget is about 2,000 minutes (D-007).
- Dependency issues here: #16 (original #13), #28 (#25), #29 (#26) are CLOSED (checked with `gh issue view`).

## Gaps against Done when
- "A manual workflow runs k6 against the API started in the job": missing. There is no `workflow_dispatch` load workflow. `ci.yml` has the building blocks (`ci.yml:354-438`), and `cron.yml` shows the trigger style.
- "with the browse, search, stream-URL and upload scenarios": missing. There is no `infra/k6/` folder. The data is partly there: seed tracks cover browse and search, but they have no stream file (`seed.py:140,372` insert tracks only), so the stream scenario needs data the repo does not make. The upload scenario needs real users.
- "and p95 thresholds": missing. The 300 ms JSON budget is stated only in docs (`docs/testing/strategy.md:112`; the issue). Upload and stream have no number. The upload PUT goes to storage and is not a JSON endpoint of the API.
- "the results are recorded in `docs/testing/load-results.md`": missing. The file does not exist. It is only named in `docs/testing/strategy.md:112`. A run on Actions has to be done by the worker (or the owner) and the numbers pasted in. A workflow cannot commit them itself under the repo rules without extra permissions.

## Stale or conflicting parts of the issue
- Issue says "stream-URL"; `docs/testing/strategy.md:23` and `plan.md:193` say "stream redirect". The code returns JSON with a presigned URL (`backend/src/watify/api/routers/tracks.py:232-236`, D-018). The scenario calls the endpoint and checks `url`. It should not follow or fetch the presigned URL, because that is the storage provider's load.
- `docs/testing/strategy.md:23,112` says the "Compose stack" and "`grafana/k6` image". D-026 says "k6 (Docker image)" (`decisions-log.md:34`). The issue says `grafana/setup-k6-action` and "API started in the job", and D-031/D-056 make Docker optional (`AGENTS.md`). Follow the issue, and fix the two strategy rows to match.
- `grafana/setup-k6-action` only installs k6 and runs nothing; the run needs `grafana/run-k6-action` or a `k6 run` step (https://github.com/grafana/setup-k6-action, seen 2026-12-11). The issue's wording "run by the setup action" is therefore loose.
- Numbering: the issue's "Depends on #13, #25, #26" and "Decisions: D-026" are original numbers (here #16, #28, #29). The docs and ADRs use original numbers.
- "Never against production without the owner's yes": nothing in the workflow stops a run against production. The seed itself refuses production (`seed.py:109`), but a k6 workflow with a `base_url` input would not. Start the API inside the job and offer no URL input; that makes the rule hold by design.
- 50 VUs against `GET /search` costs about 40 queries per page (`docs/architecture/search.md:75`). Fresh Neon free compute is far smaller than a runner, so a run on a runner with a local Postgres measures the code, not Neon. The issue does not say which one it wants.

## Risks
- Wall of 429. Registering 50 users from one IP hits `REGISTER_PER_IP_PER_HOUR` (10 by default, `settings.py:58`) and verify 20 per hour per IP. Logging in 50 users from one IP hits login 30 per 15 min (`ratelimit.py:45`), which is hard-coded. Mitigation: raise the register limit with env, and set `PROXY_SHARED_SECRET` so that setup sends `X-Proxy-Secret` plus a different `X-Client-IP` per user (`ratelimit.py:98-114`). Keep tokens in a file for k6, so each VU logs in once. Tokens expire after 15 minutes (`tokens.py:23`), so keep a run under about 12 minutes or log in again in a second setup.
- Quota. 20 drafts per user per rolling 24 hours (`settings.py:84`). Set `UPLOAD_DAILY_QUOTA` high in the job, or use one user per VU and cap iterations. A fresh Postgres in the job means no leftover rows from earlier days.
- Seeded users cannot log in (`seed.py:1-6`), so the scenarios that need a user require registering them. Anonymous browse, search and stream work with `optional_user` (`search.py:41`; `tracks.py:221`).
- Stream 409. Seeded tracks have no stream file, so every stream call would be a 409 (`service.py:193-203`) and a k6 `check` on 200 would fail. Fix: insert `track_files` rows of `kind='stream'` with a made-up `storage_key` (presigning does not need the object to exist), in a seeding script or an extension of `seed.py`. The latter changes tested code, so a new file under `infra/k6/` that writes with plain SQL is the safer choice.
- Upload creates draft tracks and files in SeaweedFS; `complete` enqueues jobs in Postgres. Without a worker those jobs wait, which is fine for an API test. Running the worker would run Essentia on the runner and push latencies far above 300 ms for everything else. Say so in the results.
- Upload scenario depends on S3. The presigned URL host must be reachable from the k6 process. In the job SeaweedFS is on localhost:8333 (`ci.yml:379`), so it works without the host trick `smoke.py:84-95` needs for compose.
- Runner CPU: API, Postgres and k6 share a 2-vCPU Ubuntu runner, so p95 will be higher than on a VPS and cannot be compared with Fly or Neon numbers. Record the runner type, the Postgres version and the seed size next to the numbers.
- Minutes (D-057). Estimated cost per dispatch: setup about 3 to 4 min (`web-e2e` took 137 to 209 s, `ci-minutes.md`, with analyzer models; this job needs no analysis group or models, so less), plus a 3 to 5 min run, so about 5 to 8 billed minutes. This is about 0.3 percent of 2,000 per run. Do not add the load job to `ci.yml`, to the gate or to the path filters: `ci.yml:529-531` lists jobs, and editing `ci.yml` makes every part run (`ci.yml:61`). Use a new file `.github/workflows/load.yml`. Workers push as few times as practical.
- Threshold failure. If the run is red (p95 over 300 ms), the issue still closes only when results are recorded; say so in the doc, with the cause, rather than loosening the number silently.
- Secrets. `PROXY_SHARED_SECRET` and the S3 keys in the job are made-up values, like `ci-access-key` in `ci.yml:380-381`. Never print tokens in k6 output; gitleaks scans pushed commits.
- A prompt-style order found in the issue text: "Run before the VPS move and before launch; never against production without the owner's yes." This is a rule for the human, not a task for the worker. No instruction in the files read tried to redirect this report.

## Proposed steps
1. Create `infra/k6/README.md`: what is here, how to run it by hand (`k6 run`) and why the base URL is never production.
2. Create `infra/k6/prepare.py` (standard library only, patterned on `infra/compose/smoke.py:99-140`):
   - registers N users (`GET /auth/terms`, `POST /auth/register`) and reads the verification link from `API_LOG_FILE` as `web/e2e/helpers.ts:69-73` does;
   - logs each user in with `X-Proxy-Secret` and a distinct `X-Client-IP`;
   - writes `tokens.json` (git-ignored, never printed);
   - connects to Postgres with `DATABASE_URL` and inserts a `kind='stream'` `track_files` row for, say, the first 200 published tracks, then writes their ids to `tracks.json`. Check the `track_files` columns in `backend/src/watify/migrations` before writing the insert.
3. Create `infra/k6/lib.js` for the base URL, tokens and shared check helpers, and `infra/k6/load.js` with scenarios run in parallel (`scenarios` with `constant-vus` or `ramping-vus`, total about 50 VUs, 2 min steady state):
   - `browse` (anonymous, 15 VUs): `GET /genres`, `GET /bpm-buckets`, `GET /tracks?sort=new&limit=20`, `GET /tracks?genre=Electronic&bpm_min=120&bpm_max=130`, then the next page by `next_cursor`. Threshold `http_req_duration{scenario:browse}` p(95)<300.
   - `search` (anonymous and signed in, 15 VUs): `GET /search?q=` for terms from `backend/tests/integration/test_search_benchmark.py` (`midnight`, `velvet dreams`, one typo such as `midngiht`), with and without `genre` and `bpm_min`. Threshold p(95)<300. If the runner cannot meet it, compare with the 200 ms in-process budget in the notes.
   - `stream` (signed in, 15 VUs): `GET /tracks/{id}/stream` for ids from `tracks.json`; check 200 and a `url`. Threshold p(95)<300. Do not fetch the presigned URL.
   - `upload` (signed in, about 5 VUs, a few iterations each): `POST /tracks` (tag `createTrack`), PUT a tiny valid file with the headers from the answer (tag `put`), `POST /tracks/{id}/complete` (tag `complete`). Use a small generated WAV or a few bytes that start `RIFF....WAVE` (`domain/tracks.py:164`); `complete` only sniffs the first bytes. Thresholds p(95)<300 on `createTrack` and `complete` only, none on the PUT. A global `http_req_failed` rate below 1 percent, and an explicit check that no 429 occurs (`checks` rate of 1 on status).
4. Create `.github/workflows/load.yml`: `on: workflow_dispatch` only (inputs: `tracks` default 10000, `vus` default 50, no URL input), `permissions: contents: read`, one job on `ubuntu-24.04` with `timeout-minutes: 20`:
   - Postgres service `pgvector/pgvector:pg18` and SeaweedFS exactly as `ci.yml:362-399`;
   - `astral-sh/setup-uv` (same pin as `ci.yml:404`), `uv sync --locked` (no analysis group), `alembic upgrade head`, the `ensure_bucket` one-liner (`ci.yml:419`), `python -m watify.seed --tracks 10000`;
   - start the API with `MAIL_BACKEND=console`, `LOG_FORMAT=json`, `API_LOG_FILE`, `REGISTER_PER_IP_PER_HOUR=100000`, `UPLOAD_DAILY_QUOTA=100000`, `PROXY_SHARED_SECRET=<made-up CI value>`, and wait for `/readyz` (`ci.yml:432-438`);
   - run `python3 infra/k6/prepare.py`;
   - `grafana/setup-k6-action@v1` pinned to a commit SHA like the other actions in `ci.yml`, with a fixed `k6-version`, then `k6 run --summary-export=k6-summary.json infra/k6/load.js`;
   - append the summary to `$GITHUB_STEP_SUMMARY` and upload `k6-summary.json` and `api.log` as an artifact (`if: always()`). Do not start a worker.
5. Dispatch the workflow once (with the human's yes, since it bills minutes), then write `docs/testing/load-results.md`: date, run URL, commit SHA, runner, seed size, VUs, the table of p50/p95/max per scenario and the threshold verdict, the 429 count (expected zero), the caveats above and a comparison with the in-process figures (`docs/architecture/search.md:56-75`).
6. Update `docs/testing/strategy.md:23,112` ("Compose stack" to "the API started in the workflow job", "stream redirect" to "stream URL"). Check whether D-026's "k6 (Docker image)" needs an ADR amendment: a short ADR in `docs/adr/` and a row in `docs/decisions-log.md` are required in the same PR if the worker treats it as a decision (the rule is in `AGENTS.md`). It looks like a small amendment to D-026; ask the owner (see Open questions).
7. Add `infra/k6/` output files (`tokens.json`, `tracks.json`) to `.gitignore`, and never commit them.
8. Close the issue with the exact comment shape from `AGENTS.md` (`done:`, `worker:`, `commit:`) once the results file exists and the workflow ran green.

## Checks the worker runs
- `cd backend && uv run ruff check . && uv run ruff format --check . && uv run pyright` only if backend files changed (none expected; `infra/k6/prepare.py` is outside `backend/`).
- `uvx pre-commit run --all-files` (after `corepack pnpm --dir web install`; `SKIP=pretty-format-kotlin` while there is no JDK). This covers gitleaks, YAML and formatting of the new files.
- `sh ./verify` (planning package check, read-only).
- `k6 run` locally only if k6 is installed; otherwise the single workflow dispatch is the test. No `uv run python -m watify.export_openapi` needed, since the API does not change.

## Open questions for the owner
- Which numbers count: a run on a GitHub runner with local Postgres (code only, the plan of the issue), or a run against a Neon dev branch (needs `DATABASE_URL` from a secret and costs compute-hours)? The proposed steps assume the runner.
- Is a short ADR amending D-026 (k6 binary through `grafana/setup-k6-action` instead of the Docker image, API started in the job) wanted, or does the issue text already count as the decision?
- Should the 300 ms threshold apply to search as well, given the 200 ms in-process budget at `docs/architecture/search.md:52`, and should `/tracks/{id}/similar` (100 ms budget) be a fifth scenario?
- Is the "yes" to dispatch the workflow (about 5 to 8 minutes billed per run) given by closing this plan, or does the owner want to start it?
- If the thresholds fail on the shared runner, should the worker raise them for the runner and record why, or leave the run red and close with the numbers?

## Sources
Repository files read (all under /home/kchrapowicz/repo/Watify):
- `briefs/issue-47-scout.md`, `AGENTS.md` (via the task context), `plan.md` (§ 13 to 15)
- `docs/decisions-log.md` (D-026, D-056, D-057), `docs/adr/0026-test-strategy-docker.md`, `docs/plan/issues.md`, `docs/testing/strategy.md`, `docs/operations/ci-minutes.md`, `docs/architecture/search.md`
- `.github/workflows/ci.yml`, `.github/workflows/cron.yml`
- `backend/src/watify/accounts/ratelimit.py`, `settings.py`, `seed.py`, `accounts/tokens.py`, `domain/tracks.py`, `tracks/service.py`
- `backend/src/watify/api/routers/uploads.py`, `tracks.py`, `search.py`, `browse.py`, `recs.py`, `health.py`, `api/pagination.py`
- `backend/tests/integration/test_search_benchmark.py`, `infra/compose/smoke.py`, `web/e2e/helpers.ts`
- `gh issue view` (read only) for #47, #16, #28, #29 on chrapson551/Watify.

Web:
- https://github.com/grafana/setup-k6-action · the action only installs k6, optional `k6-version` input, `@v1` in examples, the test run needs `run-k6-action` or a `k6 run` step · 2026-12-11. The newest release tag was not confirmed: the page shows no releases, so the worker should pin a commit SHA after looking at the repository.
