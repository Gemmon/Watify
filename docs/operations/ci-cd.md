# CI/CD setup

How code gets from a push to the hosted app (D-027, D-031), and the one-time owner setup that turns deployment on. Nothing here needs Docker on your machine.

## What happens on a push

| Push to | Workflow | What runs |
|---|---|---|
| any branch | [`ci.yml`](../../.github/workflows/ci.yml) | For the parts the push changed: backend lint, strict types, OpenAPI drift check, the migration round trip (`alembic upgrade head`, `downgrade base`, `upgrade head`) and tests against Postgres 18 with pgvector; API and worker image builds, and the API image must answer `/healthz`; web lint, typecheck and build. `ci-gate` sums it up. |
| `main` | `ci.yml`, then [`deploy.yml`](../../.github/workflows/deploy.yml) | Everything above, then, only if CI is green: API to Fly.io (`watify-api`, built on Fly's builders), web to Cloudflare Pages (`watify`), and a smoke test that `/api/healthz` on the new deployment reports the commit SHA in `X-Release`. |

The working flow: commit on a branch such as `skeleton_development`, push, wait for a green `ci-gate`, merge into `main`, push `main`. The deploy follows by itself.

Roll back: Actions → Deploy → Run workflow → enter the last good commit SHA.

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

### 3. Cloudflare (web)

1. Create the Pages project once, with production branch `main`: Workers & Pages → Create → Pages → Direct upload, name `watify`. If the name is taken, change `name` in `web/wrangler.toml`.
2. Create an API token with the permission **Account → Cloudflare Pages → Edit**.
3. Note the account id (Workers & Pages overview, right side).

### 4. GitHub repository secrets

Settings → Secrets and variables → Actions → New repository secret, or from a terminal (each command asks for the value, so it never lands in your shell history):

```sh
gh secret set DATABASE_URL --repo github.com/Gemmon/Watify
gh secret set FLY_API_TOKEN --repo github.com/Gemmon/Watify
gh secret set CLOUDFLARE_API_TOKEN --repo github.com/Gemmon/Watify
gh secret set CLOUDFLARE_ACCOUNT_ID --repo github.com/Gemmon/Watify
```

Optional: `SENTRY_DSN_API` turns on error reporting for the API.

| Secret | From | Used by |
|---|---|---|
| `DATABASE_URL` | Neon, direct connection string | API on Fly (staged as a Fly secret at each deploy) |
| `FLY_API_TOKEN` | `fly tokens create deploy --app watify-api` | deploy job `api` |
| `CLOUDFLARE_API_TOKEN` | Cloudflare token with Pages edit | deploy job `web` |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare dashboard | deploy job `web` |
| `SENTRY_DSN_API` (optional) | Sentry project `api` | API on Fly |
| `PROXY_SHARED_SECRET` (arrives with #14) | A random value you generate | Pages Function (as `X-Proxy-Secret`) and API, so the API can trust the client IP the proxy forwards for rate limits |

GitHub Free cannot hold environment secrets for a private repository, so these are repository secrets (D-031).

### 5. Check it

Push a commit to `main` (or run Actions → Deploy → Run workflow on `main`). The `smoke` job prints `healthy: <sha>`; the app answers at `https://watify.pages.dev` (or the project's own `*.pages.dev` name), the API at `/api/healthz`.

## Not covered yet

| What | Arrives with |
|---|---|
| Database migrations as Fly's release command (`alembic upgrade head`; Alembic, the migrations and `alembic.ini` are in the API image since #6) | #47 |
| Worker app (`watify-worker`) | #5 |
| Object storage (R2) secrets | #8 |
| Android build in CI | #48, when Android is back in scope |
| Security scanning (Dependabot, Semgrep, Trivy, gitleaks) | #46 |
