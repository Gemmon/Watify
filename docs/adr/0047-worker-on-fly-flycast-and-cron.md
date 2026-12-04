# D-047. Worker on Fly behind Flycast, created and deployed by the workflow after the API, and a six-hourly cron workflow

- Status: proposed
- Date: 2026-12-04
- Decided by: proposed by the worker for the worker part of #47 (claude-code), with the owner's requirement that the workflow create the app; waits for the user
- Log: [decisions log](../decisions-log.md)

## Context

Uploads are transcoded and analysed by `python -m watify.worker` (D-035, D-041, D-045), but production has no worker: `deploy.yml` deploys only the API and the web, so every upload stays queued. D-015 fixes the shape (a worker reachable only through Flycast, `auto_stop_machines = "off"`, `auto_start_machines = true`, woken by `POST {WORKER_WAKE_URL}/wake`, exiting when idle), and D-035 says periodic jobs come from `POST /internal/cron`, but nothing calls that endpoint yet. The owner cannot create an empty Fly app in the dashboard (only from GitHub or a terminal), and developer machines have no flyctl (D-031), so the app itself has to come from the workflow. Left open: the machine size, the idle timeout, how the app and its Flycast address are created, which token does it, how a worker deploy relates to the API deploy, which secrets the workflow stages, and how often and through which host the cron runs (an open question in [deployment.md](../operations/deployment.md)).

## Decision

- **App.** `infra/fly.worker.toml`: app `watify-worker` in `fra`, built from `backend/Dockerfile.worker` on Fly's remote builders, one `shared-cpu-1x` machine with 1 GB (`--ha=false`). `[http_service]` on internal port 8080 with `force_https = false`, `auto_stop_machines = "off"`, `auto_start_machines = true`, `min_machines_running = 0`, a `/healthz` check, `[[restart]] policy = "on-failure"` (an idle exit is code 0 and leaves the machine stopped), `kill_timeout = "120s"`. `WORKER_EXIT_WHEN_IDLE_SECONDS = "120"`.
- **Created by the workflow.** Job `worker` in `deploy.yml` checks the app with `flyctl status`; when Fly answers "Could not find App" it runs `flyctl apps create watify-worker --org <FLY_ORG>` (repository variable `FLY_ORG`, default `personal`). `FLY_API_TOKEN` must therefore be an org token; it deploys both apps.
- **Private only.** The job allocates the app's Flycast address once (`flyctl ips allocate-v6 --private`, only when no `private_v6` address exists), deploys with `--no-public-ips`, and warns if the app holds a public address. The API reaches it at `WORKER_WAKE_URL = "http://watify-worker.flycast"` (port 80 of the Flycast address), set in `infra/fly.api.toml` `[env]` because it is not a secret.
- **Deploy order and skips.** Job `worker` runs after job `api` succeeded, because the API's `release_command` migrates the schema the new worker expects. Nothing waits for it: `web` and `smoke` do not need it, so a failed worker deploy leaves the API and web deployed and the jobs queued. It skips with a notice, without failing, when `infra/fly.worker.toml` does not exist at the commit (a rollback to an older SHA), when `R2_ENDPOINT`, `R2_ACCESS_KEY_ID` or `R2_SECRET_ACCESS_KEY` is missing (it names them), when the token may not read the app, or when it cannot create the app (a deploy token for `watify-api`, or the name taken elsewhere); any other flyctl error fails the job.
- **Secrets.** Staged from GitHub repository secrets at each deploy: the worker gets `DATABASE_URL`, `R2_ENDPOINT`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, and when set `DATABASE_URL_UNPOOLED` and `SENTRY_DSN` (from `SENTRY_DSN_WORKER`). The API job also stages the three `R2_*` values when set, because the API presigns uploads and stream URLs. `CRON_SHARED_SECRET` is not staged: the owner sets it on `watify-api` and in GitHub. `R2_ADDRESSING_STYLE = "virtual"` is plain `[env]` in both files.
- **Cron.** `.github/workflows/cron.yml` posts to `https://watify-api.fly.dev/internal/cron` with `X-Cron-Secret` every six hours (`17 */6 * * *`) and on demand; it skips with a notice while `CRON_SHARED_SECRET` is unset, fails on a 401 or any answer other than 202, and warns when the worker was not woken.

## Reason

- 1 GB on one shared CPU: spike 001 § 1 measured a 586 MiB cgroup peak and 7.5 CPU s for a 4-minute track on 1 CPU / 1 GB, and a second CPU barely helped. The machine is billed only while it runs. #57 still confirms it on real Fly machines.
- 120 idle seconds outlast flyctl's post-deploy smoke check and catch the next upload of a batch without a cold start, at about $0.0003 per wake ($6.70 a month always on, so 120 s cost about 0.03 cents).
- Creating the app and its Flycast address in the job is the only way without flyctl on anyone's machine (D-031) and without a dashboard "create empty app"; checking first makes both steps idempotent. `--no-public-ips` stops the first deploy of an app with services from giving it public addresses, which would let anyone wake the worker.
- Deploying the worker after the migrations keeps the expand/contract rule (the previous release runs on the new schema, the new release never runs on the old one); keeping the API independent of the worker means a worker build problem never takes sign-in or playback down, and a queued job loses nothing.
- Skipping with a notice while a token or secret is missing keeps every push to `main` green, as the API and web jobs already do for missing secrets; Fly answers "Could not find App" both for a missing app and for one a deploy token of another app cannot see, so the create attempt tells the two apart and the notice names the fix.
- Staging from GitHub keeps one place for each value (D-031): the same `R2_*` values reach both apps, so they cannot drift.
- The Fly hostname needs no cookie or client IP and spends no Pages Function requests. Every six hours bounds how long a job whose wakes all failed waits (the API retries the wake for about 12 s, D-035), at about 120 Actions minutes a month; nightly would leave such a job waiting up to a day, hourly would cost about 720 minutes of the 2,000.

## Alternatives considered

- **The owner creates the app.** Needs flyctl or a dashboard path that does not exist for an empty app.
- **A per-app deploy token for the worker.** Least privilege, but it cannot create the app; an org token can, at the cost of also being able to delete apps.
- **`[[services]]` on port 8080 (`http://watify-worker.flycast:8080`).** Works the same; `[http_service]` matches the API's file and needs no port list.
- **`auto_stop_machines = "stop"`.** Fly's internal-app blueprint uses it, but the proxy would stop a machine whose only request (`/wake`) has finished while a transcode runs (D-015).
- **`fly deploy --flycast` on every deploy.** Not documented as idempotent; checking `fly ips list` first allocates exactly one address.
- **Worker before or in parallel with the API.** The new worker could run before the migration it needs.
- **Smoke test waiting for the worker.** Couples the user-facing deploy to the worker; its `/healthz` is only reachable over Flycast anyway, and flyctl already waits for the machine's health check.
- **Deploying the worker without R2 secrets.** It would start and fail every transcode until they exist; skipping says what is missing instead.
- **Cron through the Pages proxy, or nightly, or hourly.** See Reason.

## Consequences

- The first worker deploy needs `FLY_API_TOKEN` to be an org token and the three `R2_*` repository secrets ([ci-cd.md](../operations/ci-cd.md)); until then deploys stay green with a notice saying which is missing.
- Until `CRON_SHARED_SECRET` is set both in GitHub and on `watify-api`, the cron workflow skips (GitHub unset) or fails with 401 (values differ).
- A wake to a stopped machine may outlast the API's 2 s wake timeout while the machine boots; the start still happens and the worker drains the queue on start, so only the log shows a failed wake. #57 measures the cold start.
- Each API and worker deploy restages every set secret; a value changed only on Fly is overwritten by the GitHub value at the next deploy.
- The org token in `FLY_API_TOKEN` can create and delete apps in the organization; it lives only in the repository secret.

## Sources

- [Flycast](https://docs.fly.io/networking/flycast), [internal apps with autostart](https://docs.fly.io/blueprints/autostart-internal-apps/), [fly deploy](https://docs.fly.io/flyctl/cmd/fly_deploy/) (`--no-public-ips`), [fly apps create](https://docs.fly.io/flyctl/cmd/fly_apps_create/) (`--org` required without a terminal), [fly.toml reference](https://docs.fly.io/reference/configuration/) (`[[restart]]`, `kill_timeout`, `http_service`), read 2026-12-04
- [docs/spikes/001-free-tier.md](../spikes/001-free-tier.md) § 1 and § 5; D-015, D-031, D-035
