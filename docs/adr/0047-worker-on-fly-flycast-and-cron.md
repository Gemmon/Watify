# D-047. Worker on Fly behind Flycast, deployed after the API, and a six-hourly cron workflow

- Status: proposed
- Date: 2026-12-04
- Decided by: proposed by the worker for the worker part of #47 (claude-code); waits for the user
- Log: [decisions log](../decisions-log.md)

## Context

Uploads are transcoded and analysed by `python -m watify.worker` (D-035, D-041, D-045), but production has no worker: `deploy.yml` deploys only the API and the web, so every upload stays queued. D-015 fixes the shape (a worker reachable only through Flycast, `auto_stop_machines = "off"`, `auto_start_machines = true`, woken by `POST {WORKER_WAKE_URL}/wake`, exiting when idle), and D-035 says periodic jobs come from `POST /internal/cron`, but nothing calls that endpoint yet. Left open: the machine size, the idle timeout, how the Flycast address is created without flyctl on developer machines (D-031), which token deploys the second app, how a worker deploy relates to the API deploy, which secrets the workflow stages, and how often and through which host the cron runs (an open question in [deployment.md](../operations/deployment.md)).

## Decision

- **App.** `infra/fly.worker.toml`: app `watify-worker` in `fra`, built from `backend/Dockerfile.worker` on Fly's remote builders, one `shared-cpu-1x` machine with 1 GB (`--ha=false`). `[http_service]` on internal port 8080 with `force_https = false`, `auto_stop_machines = "off"`, `auto_start_machines = true`, `min_machines_running = 0`, a `/healthz` check, `[[restart]] policy = "on-failure"` (an idle exit is code 0 and leaves the machine stopped), `kill_timeout = "120s"`. `WORKER_EXIT_WHEN_IDLE_SECONDS = "120"`.
- **Private only.** The deploy job allocates the app's Flycast address once (`flyctl ips allocate-v6 --private`, only when no `private_v6` address exists), deploys with `--no-public-ips`, and warns if the app holds a public address. The API reaches it at `WORKER_WAKE_URL = "http://watify-worker.flycast"` (port 80 of the Flycast address), set in `infra/fly.api.toml` `[env]` because it is not a secret.
- **Deploy order.** Job `worker` in `deploy.yml` runs after job `api` succeeded, because the API's `release_command` migrates the schema the new worker expects. Nothing waits for it: `web` and `smoke` do not need it, so a failed worker deploy leaves the API and web deployed and the jobs queued. It skips with a notice when `infra/fly.worker.toml` does not exist at the commit (a rollback to an older SHA), or when Fly answers "Could not find App" (the app does not exist, or the token cannot see it); any other flyctl error fails the job.
- **Token.** The job uses `FLY_API_TOKEN_WORKER` (a deploy token for `watify-worker`) when set, else `FLY_API_TOKEN`, which then has to be an org token.
- **Secrets.** Both apps' secrets are staged from GitHub repository secrets at each deploy, each optional one only when set: the worker gets `DATABASE_URL`, `DATABASE_URL_UNPOOLED`, `R2_ENDPOINT`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` and `SENTRY_DSN` (from `SENTRY_DSN_WORKER`); the API also gets the three `R2_*` values and `CRON_SHARED_SECRET`. `R2_ADDRESSING_STYLE = "virtual"` is plain `[env]` in both files.
- **Cron.** `.github/workflows/cron.yml` posts to `https://watify-api.fly.dev/internal/cron` with `X-Cron-Secret` every six hours (`17 */6 * * *`) and on demand; it skips with a notice while `CRON_SHARED_SECRET` is unset, fails on a 401 or any answer other than 202, and warns when the worker was not woken.

## Reason

- 1 GB on one shared CPU: spike 001 § 1 measured a 586 MiB cgroup peak and 7.5 CPU s for a 4-minute track on 1 CPU / 1 GB, and a second CPU barely helped. The machine is billed only while it runs. #57 still confirms it on real Fly machines.
- 120 idle seconds outlast flyctl's post-deploy smoke check and catch the next upload of a batch without a cold start, at about $0.0003 per wake ($6.70 a month always on, so 120 s cost about 0.03 cents).
- Allocating the Flycast address in the job keeps setup at "create the app" for the owner, who has no flyctl in CI and the team none locally (D-031); `--no-public-ips` stops the first deploy of an app with services from giving it public addresses, which would let anyone wake the worker.
- Deploying the worker after the migrations keeps the expand/contract rule (the previous release runs on the new schema, the new release never runs on the old one); keeping the API independent of the worker means a worker build problem never takes sign-in or playback down, and a queued job loses nothing.
- Skipping on "Could not find App" keeps every push to `main` green until the owner creates the app, as the API and web jobs already do for missing secrets; Fly answers the same for a missing app and for one a scoped token cannot see, so the notice names both causes. A per-app deploy token is the least privilege; an org token can create and delete apps.
- Staging from GitHub keeps one place for each value (D-031): the same `R2_*` values reach both apps and the same `CRON_SHARED_SECRET` reaches the API and the cron workflow, so they cannot drift.
- The Fly hostname needs no cookie or client IP and spends no Pages Function requests. Every six hours bounds how long a job whose wakes all failed waits (the API retries the wake for about 12 s, D-035), at about 120 Actions minutes a month; nightly would leave such a job waiting up to a day, hourly would cost about 720 minutes of the 2,000.

## Alternatives considered

- **`[[services]]` on port 8080 (`http://watify-worker.flycast:8080`).** Works the same; `[http_service]` matches the API's file and needs no port list.
- **`auto_stop_machines = "stop"`.** Fly's internal-app blueprint uses it, but the proxy would stop a machine whose only request (`/wake`) has finished while a transcode runs (D-015).
- **`fly deploy --flycast` on every deploy.** Not documented as idempotent; checking `fly ips list` first allocates exactly one address.
- **Worker before or in parallel with the API.** The new worker could run before the migration it needs.
- **Smoke test waiting for the worker.** Couples the user-facing deploy to the worker; its `/healthz` is only reachable over Flycast anyway, and flyctl already waits for the machine's health check.
- **A repository variable to turn the worker job on.** One more manual step; the app's existence is the signal.
- **Secrets set by hand with `fly secrets set`.** Still works (staging skips unset optional secrets), but leaves the same value in two places per app.
- **Cron through the Pages proxy, or nightly, or hourly.** See Reason.

## Consequences

- The first worker deploy succeeds only after the owner creates `watify-worker` and gives the workflow a token that reaches it ([ci-cd.md](../operations/ci-cd.md)); until then deploys stay green with a notice.
- Until the `R2_*` secrets exist, the worker starts but every transcode fails and is retried, then ends `failed` (an admin can retry it); the deploy warns.
- Until `CRON_SHARED_SECRET` exists, the cron workflow skips; once it is set in GitHub, the API needs one deploy to receive it, or the next cron run fails with 401.
- A wake to a stopped machine may outlast the API's 2 s wake timeout while the machine boots; the start still happens and the worker drains the queue on start, so only the log shows a failed wake. #57 measures the cold start.
- Each API and worker deploy restages every set secret; a value changed only on Fly is overwritten by the GitHub value at the next deploy.

## Sources

- [Flycast](https://docs.fly.io/networking/flycast), [internal apps with autostart](https://docs.fly.io/blueprints/autostart-internal-apps/), [fly deploy](https://docs.fly.io/flyctl/cmd/fly_deploy/) (`--no-public-ips`), [fly.toml reference](https://docs.fly.io/reference/configuration/) (`[[restart]]`, `kill_timeout`, `http_service`), read 2026-12-04
- [docs/spikes/001-free-tier.md](../spikes/001-free-tier.md) § 1 and § 5; D-015, D-031, D-035
