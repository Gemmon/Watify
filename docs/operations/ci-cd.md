# CI/CD setup

How code gets from a push to the hosted app (D-027, D-031), and the one-time owner setup that turns deployment on. Nothing here needs Docker on your machine.

## What happens on a push

| Push to | Workflow | What runs |
|---|---|---|
| any branch | [`ci.yml`](../../.github/workflows/ci.yml) | For the parts the push changed: backend lint, strict types, OpenAPI drift check, the migration round trip (`alembic upgrade head`, `downgrade base`, `upgrade head`) and tests against Postgres 18 with pgvector; API and worker image builds, and the API image must answer `/healthz`; web lint, typecheck, unit tests, a check that `web/src/api/generated` matches `backend/openapi.json`, and build; job `web-e2e` starts the API on the Postgres service, SeaweedFS and the worker (ffmpeg), and runs the Playwright tests: the smoke test (register, verify through the console mailer's log, log in through the `/api` proxy) in Playwright's Chromium, and the player test (upload two tracks, play across three pages, next and previous, listen events reach the API) in Google Chrome, which has the AAC decoder (D-046). `ci-gate` sums it up: red when any job that ran failed or was cancelled, green when the rest passed (skipped jobs do not count). Minutes per run: [ci-minutes.md](ci-minutes.md). |
| `main` | `ci.yml`, then [`deploy.yml`](../../.github/workflows/deploy.yml) | Everything above, then, only if CI is green: API to Fly.io (`watify-api`, built on Fly's builders), then the worker (`watify-worker`, after the API's migrations; skipped with a notice until that app exists, D-047), web to Cloudflare Pages (`watify`), and a smoke test that `/api/healthz` on the new deployment reports the commit SHA in `X-Release`. The smoke test does not wait for the worker, and a failed worker deploy leaves the API and web deployed. |
| (schedule) | [`cron.yml`](../../.github/workflows/cron.yml) | Every six hours, and by hand from Actions: `POST https://watify-api.fly.dev/internal/cron` with `X-Cron-Secret`, which enqueues the periodic jobs and wakes the worker (D-035, D-047). Skipped with a notice while `CRON_SHARED_SECRET` is not set. |

The working flow: commit on a branch such as `skeleton_development`, push, wait for a green `ci-gate`, merge into `main`, push `main`. The deploy follows by itself.

Roll back: Actions → Deploy → Run workflow → enter the last good commit SHA.

## Security scanning (D-044)

Every push runs three scans, each a job that `ci-gate` needs, so a finding turns the one verdict red. None is path-filtered.

| Scanner | Where it runs | Fails on |
|---|---|---|
| gitleaks ([`ci.yml`](../../.github/workflows/ci.yml) job `gitleaks`) | the commits of the push, full history checked out | any secret pattern in the pushed commits |
| Semgrep 1.188.0 (job `semgrep`) | `backend/src`, `web/src`, `web/functions`, with the public `p/python`, `p/typescript`, `p/react` packs | any finding; a reviewed false positive is suppressed on the line above the call with `# nosemgrep: <rule>` and a reason |
| Trivy filesystem scan (job `trivy`) | the lockfiles and manifests of the repository; no image is built or pushed | HIGH or CRITICAL vulnerabilities that have a fix |

Dependabot ([`dependabot.yml`](../../.github/dependabot.yml)) opens weekly update PRs for `uv` (`/backend`), `npm` (`/web` and the root), `gradle` (`/android`), `docker` (`/backend`, both Dockerfiles) and `github-actions`. Minor and patch updates are grouped per ecosystem; major updates get one PR each. Security advisories open PRs on their own schedule.

Check the proof that gitleaks fires: push a throwaway branch with a fake key in a test file (a key shape from gitleaks' own test data), watch `gitleaks` fail and `ci-gate` go red, then `git push origin --delete <branch>`. The run ids for the proof are in [ci-minutes.md](ci-minutes.md).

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

The worker job in `deploy.yml` skips with a notice until this is done. Everything else about the app (region `fra`, 1 GB machine, private Flycast address, no public address) comes from [`infra/fly.worker.toml`](../../infra/fly.worker.toml) and the deploy job.

1. Create the app in the same organization as `watify-api`: `fly apps create watify-worker --org personal`. If the name is taken, pick another and change `app` in `infra/fly.worker.toml`, `APP` in the `worker` job of `deploy.yml` and `WORKER_WAKE_URL` in `infra/fly.api.toml` (`http://<name>.flycast`).
2. Give the workflow a token that reaches it, either:
   - (least privilege) a deploy token for the worker only, `fly tokens create deploy --app watify-worker`, saved as the repository secret `FLY_API_TOKEN_WORKER`; or
   - an org token that reaches both apps, `fly tokens create org --org personal`, saved as `FLY_API_TOKEN` in place of the API's deploy token. An org token can also create and delete apps.

   A deploy token for `watify-api` alone cannot see `watify-worker`: Fly then answers "Could not find App" and the job skips.
3. Do not allocate IP addresses by hand. The first deploy allocates the private Flycast address (`flyctl ips allocate-v6 --private`) and deploys with `--no-public-ips`; the job warns if the app ever holds a public address (release it with `fly ips release --app watify-worker <address>`).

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

For the worker and media (each command asks for the value):

```sh
gh secret set FLY_API_TOKEN_WORKER --repo github.com/Gemmon/Watify   # unless FLY_API_TOKEN is an org token
gh secret set R2_ENDPOINT --repo github.com/Gemmon/Watify
gh secret set R2_ACCESS_KEY_ID --repo github.com/Gemmon/Watify
gh secret set R2_SECRET_ACCESS_KEY --repo github.com/Gemmon/Watify
gh secret set CRON_SHARED_SECRET --repo github.com/Gemmon/Watify     # a random value, as for PROXY_SHARED_SECRET below
```

Optional: `SENTRY_DSN_API` and `SENTRY_DSN_WORKER` turn on error reporting; `DATABASE_URL_UNPOOLED` is needed only if `DATABASE_URL` is ever switched to Neon's pooled string (the worker's LISTEN/NOTIFY needs the direct one and falls back to `DATABASE_URL`).

| Secret | From | Used by |
|---|---|---|
| `DATABASE_URL` | Neon, direct connection string | API and worker on Fly (staged as a Fly secret at each deploy) |
| `DATABASE_URL_UNPOOLED` (optional) | Neon, direct connection string, if `DATABASE_URL` is the pooled one | Worker's queue connection |
| `FLY_API_TOKEN` | `fly tokens create deploy --app watify-api` (or an org token for both apps) | deploy job `api`, and `worker` when `FLY_API_TOKEN_WORKER` is not set |
| `FLY_API_TOKEN_WORKER` | `fly tokens create deploy --app watify-worker` | deploy job `worker` |
| `R2_ENDPOINT`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` | Cloudflare R2 API token for `watify-media` | API and worker on Fly (staged at each deploy); `R2_ADDRESSING_STYLE=virtual` is set in both `fly.*.toml` |
| `CRON_SHARED_SECRET` | A random value you generate | API on Fly (staged at each deploy) and the `cron.yml` workflow; after setting or changing it, run the Deploy workflow once so the API has the same value |
| `SENTRY_DSN_WORKER` (optional) | Sentry project `worker` | Worker on Fly |
| `CLOUDFLARE_API_TOKEN` | Cloudflare token with Pages edit | deploy job `web` |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare dashboard | deploy job `web` |
| `SENTRY_DSN_API` (optional) | Sentry project `api` | API on Fly |
| `JWT_SIGNING_KEYS` (#14) | You generate it: `{"<kid>":"<random value>"}`, see [auth-keys.md](auth-keys.md) | API on Fly; without it sign-in answers 503 |
| `JWT_ACTIVE_KID` (#14, only while rotating) | The kid that signs new tokens | API on Fly |
| `PROXY_SHARED_SECRET` (#14) | A random value you generate (`python -c "import secrets; print(secrets.token_urlsafe(32))"`) | API on Fly, and the Pages Function as a Pages secret of the same name (`corepack pnpm --dir web exec wrangler pages secret put PROXY_SHARED_SECRET --project-name watify`); the API trusts the client IP the proxy forwards for rate limits only when the two match |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD`, `MAIL_FROM` (#14) | The transactional email provider you pick (any SMTP relay) | API on Fly, with `MAIL_BACKEND=smtp`; until then account emails only reach the API log |

GitHub Free cannot hold environment secrets for a private repository, so these are repository secrets (D-031).

The deploy workflow stages, each only when set: on `watify-api` `DATABASE_URL`, `SENTRY_DSN_API`, `R2_ENDPOINT`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` and `CRON_SHARED_SECRET`; on `watify-worker` `DATABASE_URL`, `DATABASE_URL_UNPOOLED`, `SENTRY_DSN_WORKER` (as `SENTRY_DSN`) and the three `R2_*` values. A staged value overwrites one set by hand on Fly at the next deploy. Staging the account secrets (the JWT, proxy and SMTP ones, plus `MAIL_BACKEND=smtp` when `SMTP_HOST` is set) is still to do; until it lands, set them once with `fly secrets set --app watify-api` (they persist across deploys).

### 5. Check it

Every API deploy first runs `alembic upgrade head` as Fly's `release_command` (`infra/fly.api.toml`); a failed migration stops the deploy and the previous version keeps running.

Push a commit to `main` (or run Actions → Deploy → Run workflow on `main`). The `smoke` job prints `healthy: <sha>`; the app answers at `https://watify.pages.dev` (or the project's own `*.pages.dev` name), the API at `/api/healthz`.

The worker: the `worker` job ends when flyctl reports the machine healthy; `fly ips list --app watify-worker` shows one `private_v6` address and nothing else; about two minutes later the machine stops by itself (`fly status --app watify-worker`). Then run Actions → Cron → Run workflow: it prints `"worker_woken":true`, and `fly logs --app watify-worker` shows `worker started`. Upload a track in the web app: it becomes playable once the worker has transcoded it.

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
