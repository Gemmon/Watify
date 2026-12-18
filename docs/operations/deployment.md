# Deployment and operations (free tier)

How Watify runs at $0: the free-tier topology, environments, the deploy pipeline, migrations, rollback, secrets, provider settings, budget limits, observability, backups and what to do when something breaks. Sources: [plan.md § 14 and § 15](../../plan.md), D-006, D-007, D-015, D-016, D-022, D-023, D-027 and D-028 in [the decisions log](../decisions-log.md), issues #47 to #51 in [the approved split](../plan/issues.md), and [the ops research](../../results/ops-researcher.md).

- Status: initial version, 2026-11-22, before any account or pipeline exists. #47 adds the exact rollback steps here; #51 adds `docs/operations/backups.md`; #45 adds `docs/operations/ci-minutes.md`.
- Moving to one VPS later: [vps-migration.md](vps-migration.md).

## Free-tier topology

```mermaid
flowchart LR
  U["Browser"] --> PAGES["Cloudflare Pages: SPA"]
  U -- "/api/*" --> PF["Pages Function proxy"]
  PF -- "API_ORIGIN" --> API["Fly app watify-api, fra"]
  AND["Android app"] -- "/api/*" --> PF
  API -- "POST /wake via Flycast" --> WK["Fly app watify-worker, fra"]
  API --> NEON[("Neon Free, aws-eu-central-1")]
  WK --> NEON
  U -- "presigned PUT and GET" --> R2[("R2 watify-media")]
  AND -- "presigned PUT and GET" --> R2
  WK --> R2
  GHA["GitHub Actions"] -- "deploy, cron, backup, budget" --> API
  GHA --> PAGES
  GHA --> R2
```

| Piece | Provider and plan | Free-tier limit that matters | Decision |
|---|---|---|---|
| Web SPA and proxy | Cloudflare Pages + Pages Function | Workers Free: 100k requests a day, 10 ms CPU per request | D-003, D-023 |
| API | Fly.io Free plan, `watify-api` | $5 usage allowance a month (card required), at most 3 machines | D-006 |
| Worker | Fly.io Free plan, `watify-worker`, woken on demand | Billed only while running; shares the $5 | D-006, D-015 |
| Database and queue | Neon Free | 1 GB per project, 100 compute-hours, scale to zero after 5 minutes, 6-hour history, no real backups | D-006, D-014 |
| Object storage | Cloudflare R2 | 10 GB, 1M Class A and 10M Class B operations a month, free egress | D-016 |
| CI/CD | GitHub Actions on a private repo | About 2,000 Linux minutes a month | D-007, D-027 |
| Errors | Sentry Developer plan | 5k errors a month, 1 user (ops research) | D-028 |

## Environments

| Environment | Runs on | Started by | Purpose |
|---|---|---|---|
| Local | Native processes, no Docker (D-031): API with `uv run uvicorn --reload`, web with `corepack pnpm dev` and its `/api` proxy, a personal Neon branch, console mailer, R2 dev prefix | The developer, following `docs/operations/local-dev.md` | Development (#2) |
| CI | GitHub-hosted runners with Postgres + pgvector (and SeaweedFS from #8) service containers, plus the real API and worker image builds | `ci.yml` on every push | The staging gate: there is no hosted staging in the free phase (D-027) |
| Production | Pages + Fly + Neon + R2 | `deploy.yml` after a green CI on main, repository secrets (D-031) | Closed beta |

Per-PR preview deployments are not decided.

## CD pipeline (merge to main)

```mermaid
flowchart LR
  M["Merge to main"] --> B["Build API and worker images once (buildx, GHA cache)"]
  B --> P["Push to registry.fly.io tagged with the commit SHA"]
  P --> DA["flyctl deploy watify-api --image SHA, release_command runs alembic upgrade head once"]
  DA --> DW["flyctl deploy watify-worker --image SHA"]
  DW --> WB["Build web and wrangler pages deploy web/dist"]
  WB --> S["Smoke test: /api/healthz on the Pages domain reports the SHA"]
  S --> SR["Create the Sentry release"]
```

Draft of the commands inside `.github/workflows/deploy.yml` (#47; flags to verify there):

```sh
flyctl deploy --config infra/fly.api.toml --image registry.fly.io/watify-api:$GITHUB_SHA
flyctl deploy --config infra/fly.worker.toml --image registry.fly.io/watify-worker:$GITHUB_SHA
wrangler pages deploy web/dist --project-name watify
curl -fsS -D - https://<pages-domain>/api/healthz | grep -i "x-release: $GITHUB_SHA"
```

One artifact per commit goes from test to production; Fly builds the image for each commit on its remote builders, so nothing is pushed to GHCR and the private-package quota is not used (D-007, D-027, D-031). Android releases have their own tag pipeline ([Android guide](../mobile/android.md)).

## Migrations

- Alembic runs as Fly's `release_command` before the new API version takes traffic, so migrations run once per deploy (D-027, #47).
- Every migration is expand/contract: the release that adds a column ships before the release that stops using the old one, and drops happen one release later. This keeps the previous release working during the deploy and makes image rollback safe ([AGENTS.md](../../AGENTS.md)).
- Production never runs `alembic downgrade`; CI proves down-migrations work on a fresh container (#6).

## Rollback

| What | How | Source |
|---|---|---|
| API and worker | Redeploy the previous SHA tag: `flyctl deploy --config infra/fly.api.toml --image registry.fly.io/watify-api:<previous-sha>`, same for the worker | D-027, #47 |
| Database schema | Nothing: expand/contract means the previous release runs on the new schema | AGENTS.md |
| Web | Redeploy the previous build; the exact mechanism (rebuild the previous SHA or a Pages rollback) is open | #47 |
| Data loss | Restore the latest nightly backup (see below); the owner holds the decryption key | D-028, #51 |

#47 is done only when redeploying the previous SHA has been shown to roll back.

## Secrets

Names only; values live in GitHub repository secrets (environment secrets need GitHub Pro on a private repository, D-031) and, for runtime, in Fly app secrets that the deploy workflow stages from them (#49, [CI/CD setup](ci-cd.md)). Never in the repository ([AGENTS.md](../../AGENTS.md)).

| Name | Used by | Created in |
|---|---|---|
| `DATABASE_URL` | API, worker, backup workflow (Neon direct connection) | #49 |
| `DATABASE_URL_UNPOOLED` | Worker's queue connection (LISTEN/NOTIFY needs Neon's direct endpoint; falls back to `DATABASE_URL` when unset) | #49 |
| `JWT_SIGNING_KEYS` | API | #49 |
| `CRON_SHARED_SECRET` | API and the scheduled cron workflow (`.github/workflows/cron.yml`, every six hours, D-047) | #49 |
| `PROXY_SHARED_SECRET` | Pages Function (sends it as `X-Proxy-Secret`) and API (trusts `X-Client-IP` only when it matches, constant-time compare) | #14 |
| `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_ENDPOINT` | API, worker, backup workflow | #49 |
| `CLOUDFLARE_API_TOKEN` (scoped to Pages and R2), `CLOUDFLARE_ACCOUNT_ID` | Deploy workflow (wrangler) | #49 |
| `FLY_API_TOKEN` | Deploy workflow | #49 |
| `SENTRY_DSN_*` (api, worker, web, android), `SENTRY_AUTH_TOKEN` | Each component; release creation | #49 |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD`, `MAIL_FROM` | API mailer | #49 |
| `BACKUP_AGE_RECIPIENT` | Backup workflow (a public key; the private key stays offline with the owner) | #49 |
| `GOOGLE_WEB_CLIENT_ID`, `GOOGLE_WEB_CLIENT_SECRET`, `GOOGLE_ANDROID_CLIENT_ID` | API (Google sign-in) | #17 |
| `ANDROID_UPLOAD_KEYSTORE_BASE64`, `ANDROID_UPLOAD_KEYSTORE_PASSWORD`, `ANDROID_UPLOAD_KEY_ALIAS`, `ANDROID_UPLOAD_KEY_PASSWORD`, `PLAY_SERVICE_ACCOUNT_JSON` | Android release workflow | #39 |

Non-secret configuration read from the environment: `API_ORIGIN` (Pages Function), `WORKER_WAKE_URL` (the worker's base URL, on the API), `WORKER_EXIT_WHEN_IDLE_SECONDS` (set on Fly, unset locally and on the VPS), `WORKER_PORT` (default 8080), `ACTIVE_ANALYZER_VERSION`, `RELEASE_SHA`, `SENTRY_DSN` inside each app (D-015, #4, #5, #11). `.env.example` lists every variable with placeholders (plan.md § 1).

### Key rotation (draft)

D-022 asks for a documented rotation of the JWT signing keys. Draft until #14 fixes the format of `JWT_SIGNING_KEYS`:

1. Generate a new random key with a new `kid`.
2. Set `JWT_SIGNING_KEYS` to contain both keys, the new one marked for signing, in the GitHub repository secrets and with `flyctl secrets set` on `watify-api`.
3. Wait at least 15 minutes (the access-token lifetime) so tokens signed with the old key expire.
4. Remove the old key the same way.

Refresh tokens are random values stored hashed, not signed with these keys, so users stay signed in. For `CRON_SHARED_SECRET`, update the GitHub repository secret and the API's Fly secret together. For `PROXY_SHARED_SECRET`, set the new value on the API first while it accepts both old and new for a few minutes, then on the Pages project.

## Provider settings

### Fly.io

| Setting | `watify-api` (`infra/fly.api.toml`) | `watify-worker` (`infra/fly.worker.toml`) | Source |
|---|---|---|---|
| Region | `fra` | `fra` | plan.md § 15 |
| Exposure | Public HTTPS | Flycast private address only, `http://watify-worker.flycast` (`WORKER_WAKE_URL` on the API); deployed with `--no-public-ips` | D-015, D-047 |
| Scaling | `auto_stop_machines = "stop"`, `min_machines_running = 0` | `auto_stop_machines = "off"`, `auto_start_machines = true`: Fly's proxy never stops it mid-job (a `/wake` returns 202 at once, so the proxy sees no traffic during a transcode); it autostarts on a request to `/wake`, and the machine stops only because the process exits after `WORKER_EXIT_WHEN_IDLE_SECONDS` | D-006, D-015 |
| Release | `release_command = "alembic upgrade head"` | none | D-027 |
| Size | shared-cpu-1x (512 MB at $3.69 a month if always on, ops research) | shared-cpu-1x 1 GB ($6.70 a month if always on), billed only while running; spike 001 § 1 measured a 586 MiB peak, #57 confirms on real machines | #3, D-047 |
| Health checks | `/healthz` | `/healthz` | #4, #5 |

Autostart of a stopped machine through Flycast and staying inside the $5 allowance are **unconfirmed** until the spike (#3).

Submitted drafts awaiting their file keep the Fly worker running via delayed jobs. The first check is after 60 seconds, followed by checks every 120 seconds until the upload arrives or the link has been expired for 30 minutes. With a 15-minute link and the idle shutdown delay, a submitted upload abandoned mid-transfer can keep the worker up for about 50 minutes, estimated at $0.008 using the worker rate above. Overlapping drafts share that uptime. [D-074](../adr/0074-worker-looks-for-arrived-uploads.md)

### Neon

| Setting | Value | Source |
|---|---|---|
| Region | `aws-eu-central-1` (Frankfurt) | D-006, #49 |
| Postgres | 18 if offered, else 17 (spike) | D-014, #3 |
| Database | `watify`, direct connection in `DATABASE_URL` | #49 |
| Extensions | `vector`, `pg_trgm`, `unaccent`, `citext` (availability checked in #3) | D-014 |
| Free limits | 1 GB storage, 100 compute-hours, 5 GB transfer, scale to zero after 5 minutes; compute pauses when the hours run out | ops research |

### Cloudflare

| Setting | Value | Source |
|---|---|---|
| R2 bucket | `watify-media`, private, location Europe | D-016, #49 |
| CORS | `infra/r2-cors.json`: PUT and GET from the Pages origin and localhost | D-017, #8 |
| Lifecycle | `infra/r2-lifecycle.json`: abort incomplete uploads after 1 day, expire `backups/` after 14 days. The abort rule backs up Watify’s draft cleanup. [R2 lifecycle documentation](https://developers.cloudflare.com/r2/buckets/object-lifecycles/) | plan.md § 4, #8, D-076 |
| Presigned URLs | S3 endpoint only (not custom domains), no POST policies, expiry 1 s to 7 days | D-016, stack research |
| Pages project | `watify` (`web/wrangler.toml`); Pages Function `web/functions/api/[[path]].ts` with `API_ORIGIN` and the `PROXY_SHARED_SECRET` secret | D-023, D-031, #30 |

## Budget thresholds and the weekly check

The weekly workflow `.github/workflows/budget.yml` (also on demand) calls the Neon, Cloudflare and Fly APIs with read-only tokens, prints usage and opens or updates a GitHub issue when a threshold is crossed (D-028, #50).

| Metric | Free limit | Warn at | D-006 move trigger |
|---|---|---|---|
| Neon storage | 1 GB | 800 MB | passes about 800 MB |
| Neon compute-hours | 100 a month | 80 | run low |
| R2 storage | 10 GB | 8 GB | not a D-006 trigger (R2 stays after the move) |
| Fly bill | $5 allowance | $5 | passes $5 |
| Analysis wait | none | not defined | grows |

### Media storage

The 2026-12-17 measurements use Watify's transcode functions on a four-minute track. The
test WAVs were decoded from lossy Ogg. Peaks were about 6 KB and the two WebP covers
together about 18 KB. The stream accounts for about 99% of retained media. Before this
change, a WAV upload held about 47 MB with its stream and derived files for seven days.
[Issue #120 measurements](../plan/next/120-compression.md)

| Upload | Temporary original | Retained stream, peaks and covers |
|---|---:|---:|
| WAV, 16-bit | 42.3 MB | 4.86 MB |
| FLAC, ffmpeg level 5 | 9–13 MB on the Ogg-derived tracks. To be measured on real CD audio. | 4.86 MB on the test track |
| MP3, 320 kbps | 9.6 MB | 4.86 MB |
| MP3, 192 kbps | 5.8 MB | 4.86 MB |
| MP3, 128 kbps | 3.8 MB | 4.86 MB before D-088, about 3.9 MB after |

| Retained media | 1,000 tracks | 10,000 tracks |
|---|---:|---:|
| At 4.86 MB per track | 4.86 GB | 48.6 GB |
| At about 3.9 MB per track | about 3.9 GB | about 39 GB |

These are decimal GB and assume four-minute tracks of one bitrate class. Add backups and
originals awaiting processing, analysis or cleanup. Originals expire one hour after
successful analysis or seven days after terminal failure. The worker sweeps each time it
starts, in the background, with a daily backstop. Above the 10 GB free tier,
R2 storage at $0.015 per GB-month puts 10,000 tracks at about $0.58/month for the 160 kbps
example and $0.44/month for the 128 kbps example, for retained media alone.
[D-016](../adr/0016-object-storage-r2.md) and [D-088](../adr/0088-temporary-originals-and-audio-compression.md)

## Observability

| Signal | Where | Source |
|---|---|---|
| Errors | Sentry in API, worker, web and Android, release = commit SHA, PII scrubbed; the DSN is an env var so GlitchTip can replace Sentry | D-028, #50 |
| Logs | structlog JSON with a request id; read with `flyctl logs`; retention not researched | D-028, #4 |
| Health | `/healthz`, `/readyz`, `X-Release` | plan.md § 2, #4 |
| Usage | Weekly budget workflow | D-028, #50 |
| CI minutes | `docs/operations/ci-minutes.md` | #45 |

## Backups and the restore drill

| Item | Value | Source |
|---|---|---|
| Schedule | Nightly GitHub Actions job `.github/workflows/backup.yml` | D-028, #51 |
| Method | `pg_dump -Fc` against Neon with a matching client version, encrypted with `age` to `BACKUP_AGE_RECIPIENT` | D-028, #51 |
| Location | R2 `backups/YYYY-MM-DD.dump.age` | #51 |
| Retention | 14 days (bucket lifecycle) | D-028 |
| Cost | About 60 Actions minutes a month | D-028 |
| RPO / RTO | 24 hours / 4 hours, both derived ([non-functional requirements](../requirements/non-functional.md)) | NFR-042, NFR-043 |
| Drill | Monthly restore into a fresh Neon branch with a row-count check; steps and log in `docs/operations/backups.md` | D-028, #51 |

Draft restore (the owner runs it, because only the owner has the age private key):

```sh
# 1. download the newest dump with any S3 client pointed at R2_ENDPOINT
# 2. decrypt with the owner's offline identity file
age --decrypt -i <owner-identity-file> YYYY-MM-DD.dump.age > watify.dump
# 3. restore into a fresh Neon branch (never the production branch)
neon branches create --name restore-YYYY-MM-DD
pg_restore --clean --if-exists --no-owner -d "<restore branch connection string>" watify.dump
# 4. compare row counts with the script from #51
```

Only the database is backed up; media objects in R2 have no copy (open question in the non-functional requirements).

## Incident checklist

1. Is it up? `curl -i https://<pages-domain>/api/healthz` and `/api/readyz`; note `X-Release`.
2. Look at Sentry for new errors in that release.
3. `flyctl status` and `flyctl logs` for `watify-api` and `watify-worker`.
4. Check Neon: suspended compute, compute-hours used up, storage near 1 GB.
5. Check the Fly allowance and machine count, and R2 storage.
6. If the last deploy caused it, redeploy the previous SHA (Rollback above).
7. If data was lost or corrupted, freeze writes and restore the latest backup with the owner.
8. If a secret leaked, rotate it at the provider, update the GitHub environment and the Fly secret, and for JWT keys follow the rotation steps; revoke affected refresh-token families.
9. Write the timeline in a GitHub issue; if the fix changes how Watify is built, add an ADR and a decisions-log row.

## Open questions

- Who is on call and how fast incidents and moderation reports are answered (the launch checklist in #53 asks for a named moderator and a response time).
- Names of the read-only Neon, Cloudflare and Fly tokens the budget workflow needs (#50); #49 does not list them.
- How the web rollback is done (rebuild the previous SHA or a Pages rollback).
- Which account secrets (JWT, proxy, SMTP) the deploy stages; the split of database, R2, cron and Sentry secrets between the two Fly apps is in [ci-cd.md](ci-cd.md) (D-047).
