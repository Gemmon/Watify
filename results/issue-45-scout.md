receipt: sha256 3a66d01e84fe44d90cc1bd144a2a7b553ce1fdafe78de29e97b2fbd4f4afda1c
# Scout report: issue #45 (original #42) Web E2E suite in CI

## Summary
- The suite and the job exist and pass: `web-e2e` in `.github/workflows/ci.yml:354` runs 5 spec files (about 985 lines) against the API, worker, SeaweedFS and Postgres service started in the job. The last full `main` run (48562042229, 2026-12-10) had `web-e2e` green in about 4 minutes.
- Two clauses of Done when are not met. (1) "on main and nightly": there is no `schedule` trigger on CI, and the job runs on every push (any branch) where web or backend changed, which is what the issue says not to do. (2) Videos are not recorded (traces and the HTML report are uploaded on failure).
- "Shared auth state" is not implemented: no `storageState`; each test signs up its own account.
- D-057 (`docs/adr/0057-ci-minutes-and-verified-merges.md`) made this job path-filtered on branches and skippable on verified merges to main. Whether branch pushes should keep running E2E is a decision for the owner, because it conflicts with the issue text and plan.md § 13.
- Both dependencies (#43, #48) are closed on GitHub.
- Remaining work is small: a nightly trigger (and a decision on branch runs), video on failure, optionally shared auth state. Unchanged files are fine.
Worker: claude-sonnet-5-5 · medium

## Already in the repo
- Job `web-e2e`, Postgres 18 pgvector service container: `.github/workflows/ci.yml:354-377`.
- API started in the job with the console mailer and JSON log in `api.log`: `.github/workflows/ci.yml:418-432`; worker started `.github/workflows/ci.yml:413-416`; SeaweedFS `.github/workflows/ci.yml:380-397`; ffmpeg `.github/workflows/ci.yml:398-401`.
- Playwright installed and run (`pnpm test:e2e`, `CI=true`): `.github/workflows/ci.yml:444-458`; script `web/package.json:15`.
- Artifact upload of `web/playwright-report` and `web/test-results` on failure: `.github/workflows/ci.yml:466-474`; API and worker log tails on failure: `.github/workflows/ci.yml:459-465`.
- Config: `web/playwright.config.ts:7-39`; the web app is built and served by `vite preview` on 5173 (webServer, line 33), forwarding `/api` to `API_ORIGIN`. Not the dev server the issue names. Trace `retain-on-failure` (line 15); HTML reporter in CI (line 13); Chromium project plus a Google Chrome project for the AAC player test (lines 17-30).
- Console-mailer helper: `findLink` in `web/e2e/helpers.ts:9-29`, `signUp`/`signUpAs` in `web/e2e/helpers.ts:42-75`.
- Fixtures (generated WAV tones, `publishTrack`, `postComment`, `promoteToAdmin`): `web/e2e/fixtures.ts:7-108`; click-track WAV `web/e2e/helpers.ts:82-118`.
- Specs: `web/e2e/auth.spec.ts`, `upload.spec.ts`, `player.spec.ts`, `discovery.spec.ts` (`:81`), `account.spec.ts` (password change `:23`, report/moderate/block `:45`, account deletion `:142`, `:166`).
- `web-e2e` is part of `ci-gate`: `.github/workflows/ci.yml:531`; documented in `docs/operations/ci-cd.md:9`.
- Evidence of passing: run 48562042229 on `main` (web-e2e success, 13:58:30Z to 14:02:29Z); `gh issue view 43` and `48` show both CLOSED.

## Gaps against Done when
- "The Playwright suite runs in CI against the API and web started in the job (Postgres service container)": met (`.github/workflows/ci.yml:354-458`, `web/playwright.config.ts:33-39`).
- "on main": met in effect; `prepare` forces every part to run on `main` unless a verified merge already passed it (`.github/workflows/ci.yml:157-172`, D-057).
- "and nightly": missing. `on:` has only `push` and `workflow_dispatch` (`.github/workflows/ci.yml:11-14`). `.github/workflows/cron.yml:12-16` has a schedule, but it only POSTs to the production cron endpoint.
- "uploads traces on failure": met (`web/playwright.config.ts:15`, `.github/workflows/ci.yml:466-474`). Videos (issue "What to change") are not configured: no `video` option in `use`.
- "and passes": met on the last main run; unconfirmed for the nightly case, which does not exist yet.
- "What to change": shared auth state missing (grep for `storageState` finds nothing under `web/e2e`; specs call `signUp` per test, e.g. `web/e2e/auth.spec.ts`). The suite deliberately registers few accounts because of the per-IP limit (commit fb08c3b, `.github/workflows/ci.yml:431`).

## Stale or conflicting parts of the issue
- "Workflow on main and nightly (not on every PR, to save minutes)": the code runs it on every push to any branch when `web/` or `backend/` changed (`.github/workflows/ci.yml:162-163`, `:359`). D-057 (`docs/adr/0057-ci-minutes-and-verified-merges.md:18`) reshaped this and kept it on branches. `docs/operations/ci-cd.md:9` and `docs/operations/ci-minutes.md:66-67` count `web-e2e` in the web-only and backend runs (about 2.5 to 3.5 billed minutes each).
- "Playwright config pointing at the web dev server": it uses a production build behind `vite preview` (`web/playwright.config.ts:33`, comment lines 3-5).
- "Depends on: #43, #48": both closed. Numbers follow the +3 shift (#43 = original #40, #48 = original #45).
- D-026 says Playwright runs "against the compose stack" (decisions-log line 34), amended by D-031: there is no `compose.test.yaml`; the native job in ci.yml is the intended shape.
- plan.md § 13 (`plan.md:190`): "main and nightly, traces on failure" matches the issue, not the current per-push behaviour.
- D-027 (decisions-log line 35) is about the pipeline in general; D-057 amends when jobs run.

## Risks
- Nightly minutes: one run is about 3 to 4 billed minutes (`docs/operations/ci-minutes.md:50`); 30 runs a month is about 100 minutes of the 2,000 budget. Skip the nightly when `main` has not changed since the last green run, if you want to save it.
- Removing E2E from branch pushes saves minutes but lets failures reach main; main is the backstop (D-057) but the deploy waits for a green CI run, so a red main blocks deploys.
- `concurrency: ci-${{ github.ref }}` (`.github/workflows/ci.yml:18-20`): a scheduled run on `main` queues with push runs; it also makes a second workflow file the safer choice for nightly.
- A scheduled workflow runs only on the default branch and is disabled after 60 days without repository activity (GitHub rule, unconfirmed here, not looked up).
- Putting the nightly in `ci.yml` would break the `ci-gate` and the verified-merge logic (`prepare` uses `github.event_name`/head commit); a copy of the job in a new workflow duplicates about 100 lines. A reusable workflow (`workflow_call`) avoids the copy but changes `ci.yml` (which then runs every part).
- Shared auth state could make tests order-dependent; the suite runs `workers: 1`, `fullyParallel: false` (`web/playwright.config.ts:9-10`).
- Video on failure adds artifact size; use `video: 'retain-on-failure'`.
- The worker analysis step (model cache) makes the job slow on a cold cache (`.github/workflows/ci.yml:402-411`).

## Proposed steps
1. Get the owner's answer on branch runs (open question 1) before editing the workflow.
2. In `web/playwright.config.ts` add `video: 'retain-on-failure'` to `use`; keep `trace: 'retain-on-failure'`.
3. Nightly: either (a) add `schedule: - cron: "<off-peak minute> 3 * * *"` to `.github/workflows/ci.yml` and make `prepare` treat `schedule` like `main` (run everything, skip the verified-merge check), or (b) create `.github/workflows/e2e-nightly.yml` with the same service container and steps (or extract the job into a reusable workflow called by both). Option (b) keeps `ci-gate` untouched. Pin action SHAs as ci.yml does.
4. If the owner wants E2E off branch pushes: change `.github/workflows/ci.yml:162-163` so `e2e_changed` is false off `main`, and update `docs/operations/ci-cd.md:9`, `:27`, `docs/operations/ci-minutes.md:66-67`; record the decision in a new ADR in `docs/adr/` plus a row in `docs/decisions-log.md` (D-057 amendment). Also check `ci-gate` copes with a skipped `web-e2e`.
5. Optional: shared auth state. Add a Playwright `setup` project writing `web/e2e/.auth/user.json` via `signUpAs` (`web/e2e/helpers.ts:56`), git-ignore it, and use `storageState` in specs that only need a logged-in reader; keep per-test signups for the account-deletion and password tests.
6. Add a failure-artifact check: run once with a deliberately failing test on a throwaway branch (or `workflow_dispatch`) to confirm the trace and video upload; remove the test.
7. Update `docs/operations/ci-cd.md` row for the nightly, and `web/README.md` if it describes the e2e run (not read).
8. Run the nightly once through `workflow_dispatch` and cite the green run in the closing comment.

## Checks the worker runs
- In `web/`: `corepack pnpm install`, `corepack pnpm lint`, `corepack pnpm typecheck`, `corepack pnpm build`.
- `uvx pre-commit run --all-files` (after `corepack pnpm --dir web install`; `SKIP=pretty-format-kotlin` while there is no JDK).
- No API change, so no `openapi.json` regeneration.
- Playwright itself runs only in CI (needs Postgres, SeaweedFS, ffmpeg); push as few times as practical (D-057).

## Open questions for the owner
1. Should E2E stop running on branch pushes (as the issue and plan.md § 13 say), or keep running when web or backend change (the D-057 shape)? Stopping needs an ADR.
2. Nightly in `ci.yml` (with `prepare` changes) or a separate workflow file?
3. Skip the nightly when `main` has not changed since its last green run?
4. Is shared auth state still wanted, given the suite signs up per test on purpose (per-IP limit raised to 1000 in CI)?
5. Is the preview build (instead of the dev server) acceptable for the issue's wording? It tests what ships.

## Sources
Files read: `briefs/issue-45-scout.md`, `AGENTS.md` (from the brief's context), `.github/workflows/ci.yml` (lines 1-30, 150-180, 340-480, 531), `.github/workflows/cron.yml` (1-60), `web/playwright.config.ts`, `web/package.json` (grep), `web/e2e/helpers.ts`, `web/e2e/fixtures.ts`, `web/e2e/*.spec.ts` (grep only), `docs/decisions-log.md` (D-026, D-027, D-057 rows), `docs/adr/0057-ci-minutes-and-verified-merges.md` (grep), `docs/operations/ci-cd.md` (grep), `docs/operations/ci-minutes.md` (grep), `docs/plan/issues.md` (grep), `plan.md` § 13. I did not open ADR 0026 or 0027 in full; I read their log rows. `gh issue view 43`, `48`, `45`; `gh run list`; `gh run view 48562042229`. No web pages used (the 60-day disabling rule is from memory: unconfirmed).
