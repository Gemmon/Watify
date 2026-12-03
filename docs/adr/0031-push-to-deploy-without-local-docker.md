# D-031. Push to deploy; no Docker on developer machines

- Status: accepted
- Date: 2026-12-03
- Decided by: user, 2026-12-03 ("create a pipeline so that the code can be pushed to github and then the ci cd pushes the changes on public hosted tools so that it works automatically, i dont think we need docker locally")
- Log: [decisions log](../decisions-log.md)

## Context

D-030 made docker compose the way to run, test and lint everything, so every machine needed Docker Desktop. The team does not want Docker on developer machines. The checks that need infrastructure (Postgres, building images) still have to run somewhere before code reaches users, and the free-tier hosts (D-006) should receive every change without manual steps.

## Decision

- **Developer machines run native commands only:** `uv` in `backend/`, `corepack pnpm` in `web/`, `uvx pre-commit`. No Docker is needed locally. Tests that need Postgres run only when `TEST_DATABASE_URL` is set.
- **GitHub Actions is where everything else runs.** `.github/workflows/ci.yml` runs on every push to any branch: backend lint, strict types, OpenAPI drift check and tests against a `pgvector/pgvector:pg18` service container; the API and worker images are built, and the API image must start and answer `/healthz`; web lint, typecheck and build. Jobs run only for the parts a push changed; on `main` all run. `ci-gate` always runs and fails if any triggered job failed.
- **Every green push to `main` deploys** (`.github/workflows/deploy.yml`): the API image is built on Fly's remote builders and deployed with `--ha=false` and `RELEASE_SHA` set to the commit; the web build goes to Cloudflare Pages with `wrangler pages deploy`; a smoke test calls `/api/healthz` on the new Pages deployment and requires `X-Release` to equal the commit. A manual run with an older SHA rolls back.
- **Secrets are GitHub repository secrets**, not `production` environment secrets as D-027 said: environment secrets on a private repository need GitHub Pro. Until the secrets exist, the deploy jobs skip with a notice.
- **The Pages Function lives in `web/functions/`** with `web/wrangler.toml`, not in `infra/` as D-012 listed: wrangler picks up `functions/` next to the project it deploys, and web's eslint and tsc then check it.
- Work reaches `main` through integration branches such as `skeleton_development`, merged when their CI is green.

## Reason

No local install beyond uv and Node; one place (CI) where infrastructure-backed checks run the same way for everyone; production always runs what passed CI, identified by its commit SHA. Building on Fly's remote builders avoids a registry and Docker on any machine the team owns.

## Alternatives considered

- Keep D-030 (docker compose locally): needs Docker Desktop on every machine, which the team does not want.
- Deploy from developer machines with flyctl and wrangler: manual, unrepeatable, and secrets would live on laptops.
- Build images in Actions and push them to Fly's registry (as D-027 described): an extra login and push step for the same result as `--remote-only`; can replace it later without changing the hosts.

## Consequences

- Supersedes D-030. The compose files (#2, #40) become optional; the CI workflow is the test stack. #2 and #40 need rescoping.
- A database-backed test fails only in CI on a developer's first push; run it locally by pointing `TEST_DATABASE_URL` at any Postgres if needed.
- Without branch protection on a private Free repository (plan.md § 14), a red `ci-gate` does not block a merge; the rule is to merge only when it is green. Deploys still only follow a green CI run.
- Migrations (`alembic upgrade head` as Fly's release command) join the deploy when #6 adds Alembic; the worker app joins when #5 adds the worker.
- Owner setup (accounts, apps, secrets) is in [CI/CD setup](../operations/ci-cd.md).

## Sources

- [D-027 CI/CD on GitHub Actions](0027-ci-cd-github-actions.md), [D-030](0030-docker-compose-commands.md), [D-006 hosting](0006-hosting-free-tier-vps-ready.md)
- GitHub: environments and environment secrets in private repositories require GitHub Pro, Team or Enterprise (docs.github.com, "Managing environments for deployment").
