# VPS migration runbook

> **Draft; issue #52 dry-runs it.** The commands below are a draft written before any infrastructure exists. #52 writes `infra/compose.prod.yaml` and `infra/vps/cloud-init.yaml`, runs the whole procedure against a restored backup on a local VM or compose, and replaces this draft with the tested steps.

Watify starts on free tiers and is built so that moving the API, worker and database to one small VPS is a half-day to one-day job, because the web app and the audio never move (D-006). Sources: [plan.md § 15](../../plan.md), D-006, D-014, D-027 and D-028 in [the decisions log](../decisions-log.md), #52 in [the approved split](../plan/issues.md), and [the ops research](../../results/ops-researcher.md). The current setup is in [deployment.md](deployment.md).

## When to move

Move when any D-006 trigger holds. The weekly budget workflow (#50) reports the first four.

| Trigger (D-006) | Measured by | Warning level (#50) |
|---|---|---|
| Neon storage passes about 800 MB of the 1 GB | Budget workflow | 800 MB |
| Neon compute-hours run low (100 a month) | Budget workflow | 80 hours |
| The Fly bill passes the $5 allowance | Budget workflow | $5 |
| Analysis waits grow | Not measured yet (no issue defines it) | open |
| Real backups are needed (point-in-time recovery, not nightly dumps) | Owner decision | n/a |

Before launch and before the move, run the k6 load test (#44, D-026).

## Target setup

```mermaid
flowchart LR
  subgraph Before["Free tier"]
    PF1["Pages Function"] --> FA["Fly watify-api"]
    FA --> NE[("Neon")]
    FA --> FW["Fly watify-worker, on demand"]
    FW --> NE
  end
  subgraph After["One VPS"]
    PF2["Pages Function, new API_ORIGIN"] --> CA["Caddy, TLS"]
    CA --> VA["api"]
    VA --> VP[("postgres + pgvector")]
    VA --> VW["worker, always on"]
    VW --> VP
  end
  R2[("R2 watify-media, unchanged")]
  FW --> R2
  VW --> R2
```

| Item | Choice | Source |
|---|---|---|
| Server | Hetzner Cloud x86 VPS, sized for 2 vCPU and 4 GB RAM | plan.md § 15, #52 |
| Why x86 | essentia-tensorflow ships no Linux arm64 wheel | D-005, D-013 |
| Price | Hetzner's entry plan was EUR 5.49 a month excluding VAT; the price of the 4 GB tier is **unconfirmed** in research (DigitalOcean 2 vCPU / 4 GiB was $24 for comparison) | ops research § 4 |
| Bootstrap | `infra/vps/cloud-init.yaml`: Docker, ufw, unattended upgrades, a deploy user | #52 |
| Services | `infra/compose.prod.yaml`: `caddy` (TLS), `api`, `worker` (always on: `WORKER_EXIT_WHEN_IDLE_SECONDS` unset), `postgres` (`pgvector/pgvector`, same major as Neon); volumes and resource limits | plan.md § 15, D-014, D-015, #52 |
| Images | The same images as production, by SHA: from GHCR with a retention policy, pulled from Fly's registry, or the repo goes public (decided in this runbook) | D-027, #52 |
| Backups | Still nightly `pg_dump` + age to R2 `backups/`; research recommends pgBackRest with WAL archiving on a VPS for point-in-time recovery | D-028, ops research § 6 |

Research warns that 4 GB of RAM shared by Postgres, the API and the ML worker is tight, and that analysis competes with the API for CPU on one machine (ops research, setup B). Resource limits in `compose.prod.yaml` should cap the worker.

## Before you start

- [ ] The latest nightly backup restored cleanly in the last drill (#51).
- [ ] The dry run (#52) passed and its duration is recorded below.
- [ ] The owner is available (only the owner has the age private key and the provider accounts).
- [ ] Beta users are told about the maintenance window.
- [ ] Hostname and TLS for the VPS are settled (open question 1).
- [ ] Android and web both reach the API through the Pages proxy, so only `API_ORIGIN` changes (D-023).

## Steps (draft)

1. **Provision.** Create the VPS in the Hetzner console with `infra/vps/cloud-init.yaml` as user data. Check `ssh deploy@<vps>` works and `ufw status` allows only 22, 80 and 443.
2. **Configure.** Copy `infra/compose.prod.yaml` to the server and create its env file from the secret store; the variable names are the same as on Fly ([deployment.md](deployment.md)). `DATABASE_URL` now points at the local `postgres` service; leave `WORKER_EXIT_WHEN_IDLE_SECONDS` unset.
3. **Pull the images** of the SHA running in production:
   ```sh
   docker compose -f compose.prod.yaml pull
   docker compose -f compose.prod.yaml up -d --wait postgres
   ```
4. **Freeze writes** on the free tier so nothing is lost between dump and switch. The mechanism is open (open question 3); auto-start on Fly restarts a stopped API machine on the next request, so stopping machines alone is not enough.
5. **Dump from Neon** with a `pg_dump` of the same major version, using the Neon value of `DATABASE_URL`:
   ```sh
   pg_dump -Fc --no-owner "$DATABASE_URL" > watify-final.dump
   ```
6. **Restore on the VPS:**
   ```sh
   docker compose -f compose.prod.yaml exec -T postgres pg_restore --no-owner -U <db-user> -d watify < watify-final.dump
   docker compose -f compose.prod.yaml run --rm api alembic current
   ```
   `alembic current` must show the head of the deployed SHA.
7. **Start the stack** and smoke-test it on the VPS hostname:
   ```sh
   docker compose -f compose.prod.yaml up -d --wait
   curl -i https://<vps-hostname>/healthz
   curl -i https://<vps-hostname>/readyz
   ```
8. **Switch the proxy.** Set `API_ORIGIN` of the Pages project to the VPS URL and redeploy the Pages project if the variable change needs it (verify in #52).
9. **Repoint the jobs.** The cron workflow calls the VPS; the backup workflow dumps the VPS database (or a backup job on the VPS replaces it); the budget workflow drops its Neon and Fly checks.
10. **Verify end to end** (next section), then unfreeze.
11. **Keep the free tier** untouched for a rollback window (length open), then stop the Fly apps; keep or delete the Neon project by owner decision.

## Verification

- [ ] `https://<pages-domain>/api/healthz` returns 200 with `X-Release` equal to the deployed SHA.
- [ ] `/readyz` returns 200.
- [ ] Row counts per table match the Neon dump (row-count script from #51).
- [ ] Log in on the web (refresh cookie still works through the proxy) and on Android.
- [ ] Play a track and seek (presigned R2 URLs unchanged).
- [ ] Upload a fixture and watch it reach `ready` with analysis (worker always on).
- [ ] Search, browse and "More like this" return results.
- [ ] A test error from the API and worker reaches Sentry.
- [ ] The next nightly backup lands in R2 `backups/`.

## Rollback

1. Set `API_ORIGIN` back to the Fly API and start the Fly machines.
2. Writes made on the VPS after the switch exist only there: either dump them back to Neon (`pg_dump` on the VPS, `pg_restore` into Neon) or accept losing them. Decide before the rollback window starts; a short window keeps this small.
3. Repoint the cron and backup workflows to the free tier.
4. Record what failed in the #52 issue and in this runbook.

## What stays the same

| Stays | Why |
|---|---|
| Web SPA and Pages Function on Cloudflare Pages | Only `API_ORIGIN` changes (D-023) |
| R2 bucket `watify-media`, its keys, CORS and lifecycle rules, every storage key | Storage is reached only through the S3 API (D-006, D-016) |
| Presigned upload and stream flow | Clients still talk to R2 directly (D-017, D-018) |
| Google OAuth redirect URIs | They point at the Pages domain (#17) |
| Docker images and environment variable names | Same images everywhere, config only from env (D-006) |
| Sentry projects, SMTP provider, AcoustID key | Reached by env vars |
| CI on GitHub Actions | Unchanged; only the deploy target changes |

## What changes

| Changes | From | To |
|---|---|---|
| Database | Neon Free | `postgres` container, same major and pgvector (D-014) |
| Worker | Woken on demand, exits when idle | Always on (D-015) |
| TLS and ingress | Fly | Caddy |
| Image registry | Fly registry | GHCR with retention, Fly registry pull or public repo (D-027) |
| Rate limiting | In-process, one API machine | Revisit (plan.md § 2) |
| OS patching | Provider | Unattended upgrades from cloud-init |

## Dry-run record

| Date | Environment | Backup used | Duration | Result | Notes |
|---|---|---|---|---|---|
| (filled by #52) | | | | | |

## Open questions

1. **Hostname and TLS.** Caddy needs a DNS name for the VPS, but no domain is bought (D-023 keeps free domains). Options: buy a domain (about $10/year) or use an IP-based name such as sslip.io; #52 records the choice in the decisions log.
2. **Android base URL.** Resolved: Android calls `https://<pages-domain>/api` through the same proxy as the web (D-023), so switching `API_ORIGIN` moves both clients and no app release is needed (resolved 2026-11-22 after the docs review).
3. **Write freeze.** #52 adds a maintenance flag that makes the API answer 503 to writes during the data move.
4. **Image registry** for the VPS (GHCR with retention, Fly registry or public repo) is left to this runbook by D-027 and is not chosen yet.
5. **Backups on the VPS**: keep nightly dumps from GitHub Actions (needs network access to the VPS database) or run them on the VPS; pgBackRest is a research suggestion, not a decision.
6. Length of the rollback window and what happens to the Neon project afterwards.
