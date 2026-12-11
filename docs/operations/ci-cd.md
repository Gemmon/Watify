# CI/CD setup

How code gets from a push to the hosted app (D-027, D-031), and the one-time owner setup that turns deployment on. Nothing here needs Docker on your machine.

## What happens on a push

| Push to | Workflow | What runs |
|---|---|---|
| any branch | [`ci.yml`](../../.github/workflows/ci.yml) | Job `prepare` first: which parts the push changed (compared with `main`), the three security scans (below), and, on a branch whose `backend/openapi.json` differs from `origin/main`, the oasdiff check that fails on a breaking change such as a removed response field (D-063). Then, for the parts that changed: job `backend`, lint, strict types, OpenAPI drift check, the migration round trip (`alembic upgrade head`, `downgrade base`, `upgrade head`) and tests against Postgres 18 with pgvector, and in its "Benchmarks" step the 10,000-track search and similar benchmarks (pytest marker `benchmark`) only when `watify/search`, `watify/search_index.py`, `watify/recs`, `seed.py` or the benchmark tests change; job `web`, lint, typecheck, unit tests, a check that `web/src/api/generated` matches `backend/openapi.json`, and build; job `web-e2e` (web or backend changed) starts the API on the Postgres service, SeaweedFS and the worker (ffmpeg), and runs the Playwright tests: the smoke test (register, verify through the console mailer's log, log in through the `/api` proxy) in Playwright's Chromium, and the player test (upload two tracks, play across three pages, next and previous, listen events reach the API) in Google Chrome, which has the AAC decoder (D-046), then the contract run (D-063): `infra/contract/make_user.py` makes a verified test user and Schemathesis (pinned, seed 41, no 5xx allowed) exercises every operation except the session, credential, admin and cron ones, from the committed `backend/openapi.json`; job `images` (only when `backend/Dockerfile.*`, `backend/.dockerignore`, `backend/uv.lock`, the compose files, `.env.compose`, `infra/compose/`, `web/pnpm-lock.yaml` or `ci.yml` change) builds the API and worker images, checks that the API image answers `/healthz`, then starts the optional local stack (D-056) from them with `docker compose up --wait`, seeds, and `infra/compose/smoke.py` signs up, uploads a fixture through the API and waits for the track to be `ready` with its analysis `done`. A change to `ci.yml` runs every part. `ci-gate` sums it up: red when any job that ran failed or was cancelled, green when the rest passed (skipped jobs do not count). A newer push to the same branch cancels the running one. Minutes per run: [ci-minutes.md](ci-minutes.md). |
| `main` | `ci.yml`, then [`deploy.yml`](../../.github/workflows/deploy.yml) | Every part above, unless the push is a verified merge (next section), then, only if CI is green: API to Fly.io (`watify-api`, built on Fly's builders), then the worker (`watify-worker`, after the API's migrations; the job creates the Fly app on its first run and skips with a notice while its secrets are missing or the token cannot create apps, D-047), web to Cloudflare Pages (`watify`), and a smoke test that `/api/healthz` on the new deployment reports the commit SHA in `X-Release`. The smoke test does not wait for the worker, and a failed worker deploy leaves the API and web deployed. Runs on `main` are never cancelled: they queue in push order, so deploys follow the same order (GitHub keeps one queued run per branch; a newer push replaces a queued one, whose commit the newer one contains). |
| `main` (nightly) | `ci.yml`, trigger `schedule` (02:17 UTC) | The same run as a push to `main`: every part, including `web-e2e` (the Playwright suite), with no verified-merge skip, so the whole stack is checked daily even when nothing was pushed. It does not deploy (`deploy.yml` reacts to push runs only). It skips itself (`prepare` and `ci-gate` only) when `main`'s HEAD already has a green scheduled run. On failure the `playwright-report` artifact holds the HTML report, traces and videos of the failed tests (`trace` and `video` are `retain-on-failure`). Branch pushes keep running `web-e2e` when web or backend files change (D-057). |
| (schedule) | [`cron.yml`](../../.github/workflows/cron.yml) | Every six hours, and by hand from Actions: `POST https://watify-api.fly.dev/internal/cron` with `X-Cron-Secret`, which enqueues the periodic jobs and wakes the worker (D-035, D-047). Skipped with a notice while `CRON_SHARED_SECRET` is not set. |

The working flow: commit on a branch such as `skeleton_development`, push, wait for a green `ci-gate`, merge into `main`, push `main`. The deploy follows by itself.

Run the checks locally first (the commands in [AGENTS.md](../../AGENTS.md)) and push as few times as practical: every push is a CI run, and every job in it bills at least one minute.

Roll back: Actions → Deploy → Run workflow → enter the last good commit SHA.

## Verified merges on `main` (D-057)

A merge into `main` would run the same tests on the same files a second time. Job `prepare` skips that repeat when all of these hold for the pushed commit:

1. It is a merge commit with exactly two parents.
2. Its tree equals its second parent's tree (`git rev-parse HEAD^{tree}`): the merged branch already contained `main`, so the files are exactly the ones the branch run tested. Merging `origin/main` into the branch before the merge (the working flow) makes this hold.
3. That second parent has a successful run of `ci.yml` (GitHub API, `actions: read` with the workflow's own token). With equal trees that run used this same `ci.yml`.

Then each part that passed in that run is skipped: `backend` when its "Integration tests" step passed, the benchmarks when its "Benchmarks" step passed, `web`, `web-e2e` and `images` when the job passed, the scans when the three "Scan" steps of `prepare` passed. A part that was skipped in the branch run (its paths did not change) still runs, because every part runs on `main`; so a merge that touched only the backend still builds the images and starts the compose stack, and a docs-only merge runs everything. `ci-gate` passes and its job summary links the run it relied on. The deploy is unchanged: it waits for a green CI run on `main` and smoke-tests the new deployment.

| Case | What CI on `main` does |
|---|---|
| Merge commit (`gh pr merge --merge`), branch up to date with `main`, branch run green | Skips the parts that passed there, runs the rest; `ci-gate` cites the run |
| Squash or rebase merge, a fast-forward, or a direct push to `main` (not a merge commit with the branch head as second parent) | Everything |
| Merge commit whose tree differs from the branch head (`main` moved after the branch run, or the merge resolved conflicts) | Everything |
| Branch head with no successful run (still running, failed, cancelled, never pushed) | Everything |
| Actions → CI → Run workflow on `main` (`workflow_dispatch`) | Everything; use it to force a full run. It does not deploy (the deploy follows pushes only) |
| Re-run of a `main` run | `prepare` decides again, with the same answer |
| Any error while checking (API, git) | Everything |

## Security scanning (D-044)

Every push runs three scans, as steps of job `prepare` that `ci-gate` needs, so a finding turns the one verdict red; each runs even when an earlier one failed (D-057). None is path-filtered; a verified merge on `main` skips them because the branch run scanned the same files.

| Scanner | Where it runs | Fails on |
|---|---|---|
| gitleaks ([`ci.yml`](../../.github/workflows/ci.yml) step "Scan gitleaks") | the commits of the push, full history checked out | any secret pattern in the pushed commits |
| Semgrep 1.188.0 (step "Scan Semgrep") | `backend/src`, `web/src`, `web/functions`, with the public `p/python`, `p/typescript`, `p/react` packs | any finding; a reviewed false positive is suppressed on the line above the call with `# nosemgrep: <rule>` and a reason |
| Trivy filesystem scan (step "Scan Trivy") | the lockfiles and manifests of the repository; no image is built or pushed | HIGH or CRITICAL vulnerabilities that have a fix |

Dependabot ([`dependabot.yml`](../../.github/dependabot.yml)) opens weekly update PRs for `uv` (`/backend`), `npm` (`/web` and the root), `gradle` (`/android`), `docker` (`/backend`, both Dockerfiles) and `github-actions`. Minor and patch updates are grouped per ecosystem; major updates get one PR each. Security advisories open PRs on their own schedule.

Check the proof that gitleaks fires: push a throwaway branch with a fake key in a test file (a key shape from gitleaks' own test data), watch the gitleaks step of `prepare` fail and `ci-gate` go red, then `git push origin --delete <branch>`. The run ids for the proof are in [ci-minutes.md](ci-minutes.md).

Actions are pinned by full commit SHA with the version in a comment; Dependabot proposes the bumps.

## One-time owner setup

Until these exist, the deploy workflow skips with a notice saying which secrets are missing; CI still runs. Write secret values only into GitHub or the provider, never into the repo, an issue or a chat. This is the part of issue #49 that deployment needs today.

### 1. Neon (database)

1. Create a project in region `aws-eu-central-1` (Frankfurt), Postgres 18 if offered, else 17 (then tell the team: CI's Postgres image must match, D-014).
2. Create the database `watify`.
3. Copy the **direct** (not pooled) connection string. It may start with `postgresql://`; the app adds the driver itself.

### 2. Fly.io (API)

1. Create an account and add a payment card (required even on the free allowance).
2. Install flyctl and log in: `fly auth login`.
3. Create the app: `fly apps create watify-api --org personal`. If the name is taken, pick another and change `app` in [`infra/fly.api.toml`](../../infra/fly.api.toml) and `API_ORIGIN` in [`web/wrangler.toml`](../../web/wrangler.toml) to match.
4. Create a deploy token for that app: `fly tokens create deploy --app watify-api`.

### 2b. Fly.io (worker)

Nothing to create by hand: the `worker` job in `deploy.yml` creates the app `watify-worker` (`flyctl apps create --org personal`, or the org in the repository variable `FLY_ORG`), allocates its private Flycast address once (`flyctl ips allocate-v6 --private`), stages its secrets and deploys it with `--no-public-ips`. Region `fra`, the 1 GB machine and the rest come from [`infra/fly.worker.toml`](../../infra/fly.worker.toml).

What the job needs:

1. `FLY_API_TOKEN` must be an **org token** (Fly dashboard → your organization → Tokens → create an organization token; with flyctl, `fly tokens create org --org personal`). It replaces the API's deploy token, deploys both apps and can create apps. A deploy token for `watify-api` cannot create or see `watify-worker`: the job then skips with a notice saying so, and the API deploy is unaffected.
2. The R2 secrets below (section 4). Without them the job skips with a notice naming the missing ones.

If the name `watify-worker` is taken on Fly, the job says so; pick another and change `app` in `infra/fly.worker.toml`, `APP` in the `worker` job of `deploy.yml` and `WORKER_WAKE_URL` in `infra/fly.api.toml` (`http://<name>.flycast`).

### 3. Cloudflare (web)

1. Create the Pages project once, with production branch `main`: Workers & Pages → Create → Pages → Direct upload, name `watify`. If the name is taken, change `name` in `web/wrangler.toml`.
2. Create an API token with the permission **Account → Cloudflare Pages → Edit**.
3. Note the account id (Workers & Pages overview, right side).

### 3b. Cloudflare R2 (media, for the API and the worker)

1. R2 → Create bucket `watify-media`, location Europe (D-016). Keep it private.
2. Apply the CORS and lifecycle rules from [`infra/README.md`](../../infra/README.md#bucket-rules-r2).
3. R2 → Manage API tokens → Create API token: permission **Object Read & Write**, applied to the bucket `watify-media` only. Copy the **Access Key ID** and **Secret Access Key** (shown once) and the S3 endpoint `https://<account id>.r2.cloudflarestorage.com` (for a bucket in the EU jurisdiction, `https://<account id>.eu.r2.cloudflarestorage.com`).

### 4. GitHub repository secrets

Settings → Secrets and variables → Actions → New repository secret, or from a terminal (each command asks for the value, so it never lands in your shell history):

```sh
gh secret set DATABASE_URL --repo github.com/Gemmon/Watify
gh secret set FLY_API_TOKEN --repo github.com/Gemmon/Watify
gh secret set CLOUDFLARE_API_TOKEN --repo github.com/Gemmon/Watify
gh secret set CLOUDFLARE_ACCOUNT_ID --repo github.com/Gemmon/Watify
```

For the worker, media and the cron (each command asks for the value):

```sh
gh secret set FLY_API_TOKEN --repo github.com/Gemmon/Watify         # now an org token (section 2b)
gh secret set R2_ENDPOINT --repo github.com/Gemmon/Watify
gh secret set R2_ACCESS_KEY_ID --repo github.com/Gemmon/Watify
gh secret set R2_SECRET_ACCESS_KEY --repo github.com/Gemmon/Watify
gh secret set DATABASE_URL_UNPOOLED --repo github.com/Gemmon/Watify  # Neon's direct string, the same as DATABASE_URL today
gh secret set CRON_SHARED_SECRET --repo github.com/Gemmon/Watify     # a random value, as for PROXY_SHARED_SECRET below
```

Set the same `CRON_SHARED_SECRET` value on the API: Fly dashboard → `watify-api` → Secrets → add `CRON_SHARED_SECRET` (or `fly secrets set CRON_SHARED_SECRET --app watify-api`). The deploy workflow does not stage it.

Optional: `SENTRY_DSN_API` and `SENTRY_DSN_WORKER` turn on error reporting. `DATABASE_URL_UNPOOLED` is optional too: the worker's LISTEN/NOTIFY needs Neon's direct string and falls back to `DATABASE_URL`, which is the direct one.

| Secret | From | Used by |
|---|---|---|
| `DATABASE_URL` | Neon, direct connection string | API and worker on Fly (staged as a Fly secret at each deploy) |
| `DATABASE_URL_UNPOOLED` (optional) | Neon, direct connection string | Worker's queue connection (LISTEN/NOTIFY); falls back to `DATABASE_URL` |
| `FLY_API_TOKEN` | An org token (section 2b); a deploy token for `watify-api` deploys only the API | deploy jobs `api` and `worker` (the worker job creates its app with it) |
| `R2_ENDPOINT`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` | Cloudflare R2 API token for `watify-media` (section 3b) | API and worker on Fly (staged at each deploy; the worker job skips without them); `R2_ADDRESSING_STYLE=virtual` is set in both `fly.*.toml` |
| `CRON_SHARED_SECRET` | A random value you generate | The `cron.yml` workflow; set the same value on `watify-api` by hand (not staged) |
| `SENTRY_DSN_WORKER` (optional) | Sentry project `worker` | Worker on Fly |
| `CLOUDFLARE_API_TOKEN` | Cloudflare token with Pages edit | deploy job `web` |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare dashboard | deploy job `web` |
| `SENTRY_DSN_API` (optional) | Sentry project `api` | API on Fly |
| `JWT_SIGNING_KEYS` (#14) | You generate it: `{"<kid>":"<random value>"}`, see [auth-keys.md](auth-keys.md) | API on Fly; without it sign-in answers 503 |
| `JWT_ACTIVE_KID` (#14, only while rotating) | The kid that signs new tokens | API on Fly |
| `PROXY_SHARED_SECRET` (#14) | A random value you generate (`python -c "import secrets; print(secrets.token_urlsafe(32))"`) | API on Fly, and the Pages Function as a Pages secret of the same name (`corepack pnpm --dir web exec wrangler pages secret put PROXY_SHARED_SECRET --project-name watify`); the API trusts the client IP the proxy forwards for rate limits only when the two match |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD`, `MAIL_FROM` (#14) | The transactional email provider you pick (any SMTP relay) | API on Fly, with `MAIL_BACKEND=smtp`; until then account emails only reach the API log |

GitHub Free cannot hold environment secrets for a private repository, so these are repository secrets (D-031).

The deploy workflow stages, each only when set: on `watify-api` `DATABASE_URL`, `SENTRY_DSN_API`, `R2_ENDPOINT`, `R2_ACCESS_KEY_ID` and `R2_SECRET_ACCESS_KEY` (it presigns uploads and stream URLs); on `watify-worker` `DATABASE_URL`, `DATABASE_URL_UNPOOLED`, `SENTRY_DSN_WORKER` (as `SENTRY_DSN`) and the three `R2_*` values. A staged value overwrites one set by hand on Fly at the next deploy. Staging the account secrets (the JWT, proxy, cron and SMTP ones, plus `MAIL_BACKEND=smtp` when `SMTP_HOST` is set) is still to do; until it lands, set them once with `fly secrets set --app watify-api` (they persist across deploys).

### 5. Check it

Every API deploy first runs `alembic upgrade head` as Fly's `release_command` (`infra/fly.api.toml`); a failed migration stops the deploy and the previous version keeps running.

Push a commit to `main` (or run Actions → Deploy → Run workflow on `main`). The `smoke` job prints `healthy: <sha>`; the app answers at `https://watify.pages.dev` (or the project's own `*.pages.dev` name), the API at `/api/healthz`.

The worker: the first `worker` job prints "Created Fly app watify-worker" and ends when flyctl reports the machine healthy, with no "Worker has public IPs" warning; about two minutes later the machine stops by itself (Fly dashboard → `watify-worker` → Machines). Then run Actions → Cron → Run workflow: it prints `"worker_woken":true`, and the worker's logs in the dashboard show `worker started`. Upload a track in the web app: it becomes playable once the worker has transcoded it.

## Making `ci-gate` a required check (once GitHub Pro is active)

Not done yet: while Gemmon/Watify is private on GitHub Free, rulesets answer HTTP 403 (D-032). Merge into `main` only when the branch's latest `ci-gate` is green. When the owner has GitHub Pro (expected about 2026-12-06):

1. Run `ci.yml` at least once on `main` after the last change to its jobs, so GitHub knows the check name `ci-gate`.
2. Open github.com/Gemmon/Watify → Settings → Rules → Rulesets → New ruleset → New branch ruleset.
3. Name: `main`. Enforcement status: Active. Bypass list: leave empty.
4. Target branches: Add target → Include default branch.
5. Enable "Restrict deletions" and "Block force pushes".
6. Enable "Require status checks to pass". Add checks → type `ci-gate` and pick it (GitHub Actions). Leave "Require branches to be up to date before merging" off at first: with the push-only trigger (D-040) a run exists only for the branch's own commits.
7. Enable "Require a pull request before merging" only if the team wants it; the working flow in D-031 may also merge locally and push `main`, which a pull-request rule would block.
8. Create. Check with a throwaway branch whose `ci-gate` is red (for example the stale `openapi.json` case in [ci-minutes.md](ci-minutes.md)): the merge button must stay disabled.
9. Only `ci-gate` is required, never `backend`, `images` or `web`: those are skipped on some pushes, and a skipped required check never reports. `ci-gate` always runs and fails when any triggered job fails.
10. Record the change as a new decision superseding D-032 (ADR plus a row in the decisions log).

## Not covered yet

| What | Arrives with |
|---|---|
| Sentry release in the deploy, rollback runbook | #47 |
| Android build in CI | #48, when Android is back in scope |
| Trivy on the built images (the filesystem scan covers the lockfiles today) | Deferred, D-044 |
