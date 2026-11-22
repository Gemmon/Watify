receipt: sha256 e27ac257179c4ae4cd130ad9b767cbb5acaa0426e32bcc19d170f1165ee4e5f2

# Watify: CI/CD, testing and hosting options (ops-researcher, skill stack-research v1)

Date seen for all sources: 2026-11-22 unless noted. Method: WebFetch on vendor pages. The fetch tool summarises pages with a small model, so some figures are derived or incomplete; each such case is marked "unconfirmed" or "derived". Many pages carry no date; that is stated. No page I read contained an instruction aimed at me.

## Summary

- CI: GitHub Actions is the default. Private repo on Free gets $12 of compute (about 2,000 Linux 2-core min); standard runners on public repos do not draw from it. macOS is $0.062/min (10x Linux), so keep macOS jobs off every PR.
- Docker layer cache: buildx `type=gha,mode=max` works (only cache service v2; v1 shut down 2025-04-15). Free repo cache is 10 GB per repo, shared by all workflows.
- GHCR is "currently free" for storage and bandwidth (GitHub promises one month notice). Private-package quotas on Free: 500 MB storage, 1 GB transfer, shared with Actions artifacts; verify before relying on it for a few-hundred-MB ML image on a private repo.
- Tests: Testcontainers (Python and Node both listed), Schemathesis (MIT), Playwright (v1.65.1 seen), k6 (v2.4.0 seen), Maestro for mobile E2E (YAML; works with RN and Flutter in practice, platform list unconfirmed on the page I read). Patrol 4.11.0 (Apache-2.0) for Flutter.
- Free hosting that still exists (2026): Fly Free plan ($5/month usage allowance, card needed, 3 machines max), Render Free (web sleeps after 15 min, Postgres expires after 30 days), Neon Free (1 GB per project, scale to zero), Cloudflare Workers/Pages free, R2 10 GB, Vercel Hobby, Grafana Cloud free, Sentry free, Upstash Redis free. Heroku and Koyeb pages showed no free compute tier.
- Free tiers cannot host the audio-analysis worker (ML, 1-2 GB RAM) without sleeping or exhausting credits. This is the first wall for the $0 setup.
- About $25/month: one VPS (DigitalOcean 2 vCPU/4 GB is $24; Hetzner entry shared plan is EUR 5.49, larger tiers unconfirmed) running Coolify or Kamal, plus R2. About $100/month: managed Postgres (Fly MPG from $38, Neon Launch pay-as-you-go) plus separate API and worker machines.
- Biggest cost driver is not compute but audio egress: R2 and Railway object storage have free egress; Fly is $0.02/GB (NA/EU); Vercel Pro beyond 1 TB is $0.15/GB. Serve audio from R2, not from the app.
- Mobile: Expo free tier gives 15 Android + 15 iOS builds per month on a low-priority queue ("90+ minutes" peak wait); Starter is $19/month. Apple Developer Program is $99/year. Codemagic free: 500 macOS M2 min/month.
- Security: Dependabot + Renovate (AGPL-3.0, free self-host), Trivy v0.76.2 (2026-11-05), CodeQL free on public repos but needs GitHub Code Security license on private (page wording; public status not stated explicitly), Semgrep free edition (10 contributors, no secrets detection).
- Not confirmed (see Risks): Cloud Run and Azure Container Apps exact unit prices, Render paid prices, Hetzner mid-tier prices, GitHub branch-protection availability for private Free repos, licenses for Trivy, k6, Playwright, Kamal, Coolify.

## 1. CI (GitHub Actions)

| Item | Finding | Source |
|---|---|---|
| Free minutes | Free plan $12 compute (about 2,000 Linux 2-core min); Pro/Team $18 (about 3,000); standard runners on public repos and self-hosted runners do not draw from it | S1 |
| Prices per min | Linux 2-core x64 $0.006; Linux 2-core arm64 $0.005; Windows $0.010; macOS 3-4 core $0.062 | S1 |
| Storage | Free: artifacts+Packages 500 MB, cache 10 GB per repo; overage $0.25/GB-mo (artifacts), $0.07/GB-mo (cache) | S1 |
| Docker cache | `cache-from: type=gha`, `cache-to: type=gha,mode=max`; needs Buildx >= 0.21, BuildKit >= 0.20; read-only cache on `pull_request_target`/`issue_comment`; registry cache (`type=registry`) is the alternative and supports `max` | S2 |
| Monorepo path filters | Use `on.pull_request.paths`. Caveat: a required check skipped by a path filter stays "pending" and blocks merge; fix with an always-running gate job that checks changed paths. Unconfirmed in my fetched docs (the branch-protection page I read only warns that job names must be unique across workflows); this is from general knowledge, not a finding. | S3 |
| Required checks / branch protection | Page says branch restrictions exist for public repos on Free orgs and all repos on Team/Enterprise; whether required status checks work on private Free repos is unconfirmed on the page I read | S3 |
| macOS | $0.062/min: a 20-minute iOS job is about $1.24 | S1 |

Recommendation: GitHub Actions, one workflow per component with path filters plus a single always-run "ci-gate" job as the only required check. Keep the repo public if the budget is $0 (unlimited standard-runner minutes, CodeQL free); if private, 2,000 min/month is enough for roughly 100 PRs at 20 min each, but ML-image builds and any macOS use will exceed it.
Would change if: private repo with heavy ML image builds (use cache aggressively, or self-hosted runner on the VPS) or if you need iOS CI on every PR (use Expo EAS or Codemagic instead of Actions macOS).

## 2. Containers

| Area | Option | Notes | Source |
|---|---|---|---|
| Build | Multi-stage, named stages, BuildKit builds only the stages the target needs | Official recommendation | S4 |
| Worker base image | `python:3.x-slim` + ffmpeg from apt (or static ffmpeg binary copied from a build stage); torch CPU wheels | Slim over distroless: distroless has no apt/ffmpeg and complicates native libs. This is a judgment, not sourced. | judgment |
| API image | Slim or distroless for a Node/Go/Python API | Distroless viable for API only if no native deps; unconfirmed for the not-yet-chosen stack | judgment |
| arm64 | Hetzner Arm and AWS Graviton are cheaper (Fargate ARM $0.03238 vs x86 $0.04048 per vCPU-hour, derived) ; GH arm64 runner $0.005/min | Build multi-arch with buildx; ML wheels for aarch64 must be checked per library (unconfirmed) | S1, S9 |
| Compose | `compose.yaml` for dev; separate `compose.test.yaml` for CI with Postgres+pgvector, Redis, MinIO | Standard practice | judgment |
| Registry | GHCR: "currently free" storage and bandwidth; private quota Free 500 MB / 1 GB per month; `GITHUB_TOKEN` pulls from Actions do not count | One-month notice before change | S5 |
| Registry alternatives | Docker Hub, Fly registry, provider registries | not researched (limits unconfirmed) | none |

Recommendation: multi-stage Dockerfiles, `python:slim` for workers (model weights downloaded at runtime to a volume or R2, not baked in, to keep image small), GHCR for images, compose for local and test.
Would change if: private repo and image > 500 MB with many pulls from outside Actions (move to a registry with explicit pricing) or if an arm64-incompatible ML dependency appears.

## 3. Tests with Docker

| Tool | Status found | License | Use | Source |
|---|---|---|---|---|
| Testcontainers | Python and Node.js both listed as supported (testcontainers-python, testcontainers-node) | not stated on page; commonly MIT (unconfirmed) | Real Postgres/pgvector/Redis in tests | S6 |
| compose-based integration tests | `docker compose up --wait` then run tests in CI | n/a | Simpler for multi-service flows | judgment |
| Schemathesis | MIT; OpenAPI, GraphQL, gRPC; stateful tests; GitHub Action `schemathesis/action@v3`; latest version not shown | MIT | Contract/fuzz from OpenAPI | S7 |
| Playwright | v1.65.1 "Latest", published 13 Nov (page footer 2026; year not shown) | not stated on page; Apache-2.0 per general knowledge (unconfirmed) | Web E2E | S8 |
| Maestro | YAML flows for mobile and web UI; Maestro Cloud integrates with GitHub Actions; platforms and license not on page | unconfirmed | Mobile E2E, framework-neutral | S10 |
| Detox | MIT; Android+iOS; RN 0.77-0.84 supported; real-device iOS not supported | MIT | RN-only E2E | S11 |
| Patrol / integration_test | Patrol 4.11.0 published about 19 days before seen; Apache-2.0; adds native interactions (permissions, notifications) | Apache-2.0 | Flutter E2E | S12 |
| k6 | v2.4.0 "Latest" released 12 Nov (year not shown); v1.8.3 patch 13 Nov | AGPL-3.0 per general knowledge; page did not state it (unconfirmed) | Load tests | S13 |
| Audio fixtures | Generate short sine/noise clips with ffmpeg in the test (no licensing issue); for real music use CC0/public-domain sets and record the license per file. Free Music Archive legal page returned 404; Jamendo/Freesound terms not read | n/a | Fixtures | unconfirmed |

Recommendation: Testcontainers for unit-integration (Python and Node), compose for end-to-end CI, Schemathesis on the API, Playwright for web, Maestro for mobile (one tool for either RN or Flutter, keeps the mobile decision open), k6 nightly against staging; fixtures generated by ffmpeg plus a handful of CC0 tracks with a LICENSES file.
Would change if: team picks Flutter and wants widget-level native tests (add Patrol) or RN-only and wants gray-box tests (Detox).

## 4. Hosting (prices as read on 2026-11-22)

| Provider | Free tier in 2026 | Paid prices found | Limits that bite | Source |
|---|---|---|---|---|
| Fly.io | Free plan: $5 usage per month with a card ($1 credit without card), max 3 machines | shared-cpu-1x 256 MB $2.19; 512 MB $3.69; 1 GB $6.70; shared-cpu-2x 2 GB $13.39; volume $0.15/GB; egress $0.02/GB NA/EU; Managed Postgres Basic $38/mo, storage $0.28/GB (a $4 Developer plan is mentioned) | MPG pgvector support unconfirmed | S14 |
| Render | Free web: sleeps after 15 min, ~1 min wake, 750 h/mo, no disk; Free Postgres 1 GB expires after 30 days (+14 days grace), no backups; Free Key Value in-memory | Paid instance and Postgres prices not readable from fetched pages (unconfirmed) | Sleep, no disk, expiring DB | S15 |
| Railway | No permanent free; trial $5 one-time for 30 days | Hobby $5/mo incl. $5 credit; Pro $20 incl. $20; CPU about $20/vCPU-mo; RAM about $10/GB-mo; volume about $0.15/GB-mo; egress $0.05/GB; object storage $0.015/GB-mo, free egress | Usage billed on top of plan | S16 |
| Koyeb | No free/Starter plan on page; Pro $29/mo (+compute, $10 included); Scale $299 | Serverless Postgres Small $29.76/mo, storage $0.50/GB; egress 1 TB included then $0.02/GB (FAQ conflicts, $0.04) | No free tier now | S17 |
| Northflank | Sandbox: up to $20/mo of resources, 2 services, 2 jobs, 1 database, no card | $0.01667/vCPU-h, $0.00833/GB-h (about $12/vCPU-mo, $6/GB-mo, derived); Postgres example $13.17/mo (10 GB; compute size not stated) | Sandbox cap | S18 |
| Heroku | No free dyno or DB on page | Eco $5 (sleeps), Basic $7, Standard-1X $25; Postgres Essential-0 $5, -1 $9, -2 $20 (32 GB); Key-Value Mini $3 | 0.5 GB RAM dynos too small for ML | S19 |
| Hetzner Cloud | none | Regular Performance from EUR 5.49 (CPX02), up to EUR 110.99; Cost-Optimized from EUR 5.99 ("currently not available" on one listing); EU 20 TB traffic included, US 1 TB; backups from EUR 1.098/mo; excl. VAT. Mid-tier prices unconfirmed (price-adjustment page 404) | Pricing excl. VAT | S9 |
| DigitalOcean | none | Basic droplet: 1 GiB $6; 2 GiB $12; 2 vCPU/2 GiB $18; 2 vCPU/4 GiB $24; 4 vCPU/8 GiB $48; transfer 500 GiB-6 TB | none | S20 |
| Self-hosted PaaS | Coolify: self-hosted, apps/databases/300+ service templates, API/CLI; license, S3 backups, previews not stated on page read. Kamal: zero-downtime deploys, accessories; docs v2.12.0; license not on page | free software | You own upgrades, backups, security | S21, S22 |
| Neon (Postgres) | Free: 1 GB per project (20 GB total), 100 CU-h/project, 5 GB transfer, scale to zero after 5 min, pgvector on all plans | Launch pay-as-you-go: $0.106/CU-h, $0.35/GB-mo, 500 GB transfer then $0.10/GB; about $15/mo small intermittent DB | Compute pauses if 100 CU-h used | S23 |
| Supabase | Free: 500 MB DB, 1 GB files, 5 GB egress, paused after 1 week inactivity, no automatic backups, 2 projects | Pro from $25/mo: 8 GB DB, 100 GB files, 250 GB egress, daily backups 7 days, PITR add-on $100/mo | Pause on free | S24 |
| Aiven, Crunchy Bridge | not researched; unconfirmed | | | none |
| Cloudflare | Workers Free 100k req/day; Pages Functions are billed as Workers; R2 free 10 GB, 1M Class A, 10M Class B per month | Workers Paid $5/mo min (10M req); R2 $0.015/GB-mo, Class A $4.50/M, Class B $0.36/M, egress free via Workers/S3/r2.dev | 10 ms CPU on free Workers | S25, S26 |
| Vercel | Hobby: 100 GB bandwidth, 1M requests, 4 h Fluid CPU; capped; commercial-use terms not confirmed on page | Pro $20/mo incl. 1 TB then from $0.15/GB | Hobby terms (read before commercial use) | S27 |
| Netlify | Free: 300 credits; credit-based (production deploy 15, bandwidth 20/GB, compute 10/GB-h) | Personal $9 (1,000 credits); Pro $20 (3,000) | Credits run out | S28 |
| Backblaze B2 | first 10 GB free | $6.95/TB-mo; egress free up to 3x stored, then $0.01/GB | none | S29 |
| Upstash Redis | Free: 250 MB, 10 GB bandwidth, 500K commands, 1 DB | $0.20 per 100K commands; storage $0.25/GB after 1 GB | Command count with queue polling | S30 |
| AWS Fargate | none | us-east-1 Linux x86 $0.04048/vCPU-h, $0.00445/GB-h; ARM $0.03238 and $0.00356 (derived from examples, rate tables did not render) | Need ALB, RDS etc. on top | S31 |
| GCP Cloud Run | Free monthly 180k vCPU-s, 360k GiB-s, 2M requests per billing account (from model memory, page did not render: unconfirmed) | unit prices unconfirmed | Not verified | S32 |
| Azure Container Apps | Free grant per subscription 180k vCPU-s, 360k GiB-s, 2M requests (read) | unit prices not rendered: unconfirmed | | S33 |

Recommendation: start on Cloudflare Pages (web) + R2 (audio, free egress) + Neon or a VPS-local Postgres, API and worker on Fly (budget $0-25) or a Hetzner/DigitalOcean VPS with Coolify. Use big clouds only if credits or compliance demand it.
Would change if: audio streaming volume is high (R2 or B2 absorb it; Fly/Vercel egress would not), or you need an SLA (managed Postgres with PITR such as Supabase Pro/Neon Launch/Fly MPG).

## 5. CD

| Topic | Options | Notes | Source |
|---|---|---|---|
| Environments | GitHub Environments with protection rules and branch restrictions; preview per PR via Fly/Render/Railway or Coolify PR deploys (previews in Coolify unconfirmed) | Cloudflare Pages/Vercel give per-PR previews for frontends (general knowledge, unconfirmed on pages read) | S34 |
| Migrations | Run as a pre-deploy step (Fly `release_command`, compose job, or CI job) with expand/contract changes so old and new code both work | Standard practice, judgment | judgment |
| Zero-downtime | Kamal (rolling restarts, zero-downtime stated); Heroku Standard preboot; Fly rolling deploys (unconfirmed on page) | | S22, S19 |
| Rollbacks | Redeploy previous image tag from GHCR; migrations must be backward compatible | | judgment |
| Secrets | OIDC from Actions to cloud (`id-token: write`, at least one claim condition required); Doppler Developer plan: free for 3 users, 10 projects, 3-day logs, Team $21/user/mo; SOPS not researched | Dependabot jobs use a different `event_name` claim | S34, S35 |
| Domains/TLS | Cloudflare DNS + managed TLS; Coolify/Kamal use Let's Encrypt (unconfirmed on pages read) | | none |

Recommendation: GitHub Environments (staging auto from main, production with manual approval), OIDC wherever the target supports it, otherwise environment-scoped secrets; migrations as a gated pre-deploy step; rollback by image tag.
Would change if: team grows beyond 3 (Doppler Team cost) or compliance needs audit logs of secret access.

## 6. Observability and backups

| Need | Option | Limits and price | Source |
|---|---|---|---|
| Errors | Sentry Developer (free): 5k errors, 1 user; Team $29/mo ($26 annual), 50k errors, unlimited users | Free is single-user | S36 |
| Errors (cheaper/self-host) | GlitchTip: Sentry-SDK compatible; hosted Free 1,000 events/mo (30 days); Small $15 (100k events, 90 days); also includes uptime monitoring; self-hostable | | S37 |
| Logs/metrics/traces | Grafana Cloud free: 10k metric series, 50 GB logs, 50 GB traces, 14 days retention, 3 users | Retention 14 days | S38 |
| OpenTelemetry | Instrument with OTel SDKs; export to Grafana Cloud | Not separately researched | none |
| Uptime | GlitchTip uptime monitoring (above); other free monitors not researched | | S37 |
| Postgres backups | pgBackRest v2.60.1 (MIT) with S3-compatible repo (R2/B2), full/incremental/PITR; WAL-G not researched (unconfirmed); provider snapshots: Neon history window 6 h on Free; Supabase daily 7 days on Pro, none on Free; Render free no backups; Hetzner backups from EUR 1.098/mo; Fly volume snapshots $0.08/GB-mo with first 10 GB free | Free tiers mostly mean no real backups | S39, S23, S24, S15, S9, S14 |
| Object storage lifecycle | R2 and B2 lifecycle rules exist (unconfirmed on pages read); keep original uploads, expire temporary transcodes | | none |

Recommendation: Sentry free (or GlitchTip) + Grafana Cloud free from day one; nightly `pg_dump` to R2 on the $0 tier, pgBackRest with WAL archiving on a VPS, provider PITR on managed tiers.
Would change if: you exceed 5k errors/month or need multiple Sentry users (GlitchTip Small $15 or Sentry Team $29).

## 7. Mobile CI/CD

| Option | Free tier | Paid | Notes | Source |
|---|---|---|---|---|
| Expo EAS | Free: 15 Android + 15 iOS builds/mo, low queue priority ("90+ minute" waits at peak), 1,000 update MAUs (capped) | Starter $19/mo (+usage) with $45 build credit, 3,000 MAUs; Production $199/mo with $225 credit, 50,000 MAUs; iOS build $2 (medium) or $4 (large) after credit | Updates (OTA) only for RN/Expo | S40 |
| Codemagic | 500 free macOS M2 min/mo, 1 parallel build | Pay-as-you-go: Mac mini M2 $0.095/min, M4 $0.114/min | Works for Flutter and RN | S41 |
| GitHub Actions macOS | Counts against $12 on private repos; free on public repos (standard runners) | $0.062/min | Cheapest per minute | S1 |
| Fastlane | not researched; unconfirmed | | | none |
| Store accounts | Apple Developer Program $99/year; Google Play fee not researched (unconfirmed) | | TestFlight tester limits not on page read | S42 |

Recommendation: if React Native: EAS Free for builds/submits plus Actions for tests; if Flutter: Actions macOS on a public repo or Codemagic free. Internal testing through TestFlight and Play internal track.
Would change if: more than about 30 builds/month or time-sensitive builds (Starter $19, or Actions macOS at $0.062/min).

## 8. Security in the pipeline

| Need | Option | Facts | Source |
|---|---|---|---|
| Dependencies | Dependabot (pip, uv, npm, docker, docker-compose, github-actions appear in options page; free-for-all not stated on page read) | | S43 |
| Dependencies | Renovate: AGPL-3.0-only; self-host (npm package or GHCR image) or Mend-hosted app | | S44 |
| Container scan | Trivy v0.76.2 released 2026-11-05 (fixes musl CVE in images; v0.76.1 on 2026-10-21 added CA-distrust mitigations); license not on page read | Pin the version and verify releases | S45 |
| Container scan | Grype not researched (unconfirmed) | | none |
| SAST | CodeQL: private repos need a GitHub Code Security license; public not stated explicitly | Runs on Actions minutes | S46 |
| SAST | Semgrep Free: up to 10 contributors, 10 repos, no secrets detection; OSS engine license unconfirmed | | S47 |
| Secret scanning | GitHub secret scanning: not researched (unconfirmed) | | none |

Recommendation: Dependabot (or Renovate) + Trivy on built images + CodeQL (public repo) or Semgrep (private repo); fail PRs on high/critical only.
Would change if: repo is private and you do not buy Code Security (switch to Semgrep Free).

## Three deployment setups

### Setup A: $0 (free tiers)
| Service | Plan | Monthly |
|---|---|---|
| Frontend | Cloudflare Pages / Workers Free | $0 |
| API | Fly Free plan, shared-cpu-1x 512 MB $3.69 (covered by $5 allowance) | $0 nominal |
| Worker | Fly machine started on demand, shared-cpu-1x 1 GB $6.70 only while running | $0 only if under the remaining $1.31 of allowance, else small overage |
| Postgres + pgvector | Neon Free (1 GB, 100 CU-h, scale to zero) | $0 |
| Redis | Upstash Free (250 MB, 500K commands) | $0 |
| Audio | R2 free (10 GB, 1M Class A, 10M Class B, free egress) | $0 |
| Observability | Sentry Free, Grafana Cloud free, GitHub Actions on public repo | $0 |
| Total | | about $0, possibly a few dollars |
Limits that bite first: (1) ML worker RAM/CPU vs the $5 Fly allowance; (2) Neon 1 GB storage (pgvector embeddings grow fast) and 100 CU-h; (3) R2 10 GB of audio; (4) Upstash 500K commands/month if the worker polls; (5) Fly Free needs a card and 3-machine cap; (6) no real backups. Alternative: Render Free sleeps after 15 min and its Postgres dies after 30 days, so it is a demo-only option. Sources: S14, S15, S23, S25, S26, S30, S36, S38.

### Setup B: up to about $25/month
| Service | Plan | Monthly |
|---|---|---|
| VPS | DigitalOcean 2 vCPU/4 GiB $24 (confirmed price) or Hetzner Regular Performance (entry EUR 5.49 confirmed, 4 GB tier price unconfirmed) | $24 (DO) |
| PaaS layer | Coolify self-hosted (API, worker, Postgres+pgvector, Redis in containers) | $0 |
| Audio | R2 about 50 GB at $0.015/GB, operations in free quota | about $0.75 |
| Frontend | Cloudflare Pages | $0 |
| Backups | pgBackRest or pg_dump to R2 (a few GB) | about $0.10 |
| Observability | Sentry Free, Grafana Cloud free | $0 |
| Total | | about $25 |
Limits that bite first: single machine (no HA, 4 GB RAM shared by Postgres, Redis, API and ML worker; ML analysis will compete with the API for CPU); you maintain Postgres upgrades and backups; Coolify/Kamal previews unconfirmed; 4 GiB RAM is tight with torch. Sources: S20, S9, S21, S22, S25, S26, S39.

### Setup C: up to about $100/month, scales
| Service | Plan | Monthly |
|---|---|---|
| API | Fly 2x shared-cpu-1x 1 GB at $6.70 | $13.40 |
| Workers | Fly 2x shared-cpu-2x 2 GB at $13.39 (scale on queue depth) | $26.78 |
| Postgres | Fly Managed Postgres Basic $38 + 20 GB at $0.28 (pgvector unconfirmed; Neon Launch is the confirmed-pgvector alternative, about $15-40) | about $43.60 |
| Redis | Upstash pay-as-you-go | about $2 |
| Audio | R2 about 300 GB: $4.50 + operations about $1 | about $5.50 |
| Frontend | Cloudflare Workers Paid | $5 |
| Errors | Sentry Free or GlitchTip Small $15 | $0-15 |
| Total | | about $96-111 |
Limits that bite first: worker throughput (add machines), Postgres CPU for pgvector similarity queries, egress at $0.02/GB if audio ever bypasses R2, Sentry free single user. Trim by using Neon Launch instead of Fly MPG. Sources: S14, S23, S25, S26, S30, S36, S37.

## Pipeline sketch

Pull-request pipeline (path-filtered; one required "ci-gate" job):
1. Detect changed paths (api, worker, web, mobile, infra).
2. Lint, type-check, unit tests per changed component.
3. Build Docker images with buildx and GHA cache (no push, or push PR-tagged to GHCR).
4. Integration tests: Testcontainers or `docker compose -f compose.test.yaml up --wait` (Postgres+pgvector, Redis, MinIO).
5. Schemathesis against the running API container using the OpenAPI schema.
6. Playwright E2E against the compose stack (web changes only).
7. Security: Dependabot/Renovate PRs, Trivy on built images, CodeQL or Semgrep, secret scanning.
8. Optional per-PR preview deploy; Maestro mobile smoke only on a label or nightly (macOS minutes are costly).

Main-branch pipeline:
1. Re-run steps 2-7 on merged code.
2. Build and push images to GHCR tagged with the commit SHA (multi-arch if the host is Arm).
3. Deploy to staging (GitHub Environment, OIDC or scoped secrets); run DB migration as a pre-deploy step; smoke test.
4. k6 load test (nightly, not every merge) against staging.
5. Manual approval, then production deploy (rolling, zero-downtime); migration first; health checks.
6. Rollback: redeploy previous SHA tag.
7. Mobile: EAS Build/Submit (or Codemagic) on release tags; EAS Update for OTA JS changes (RN only).

## Risks and open questions

- Team size, repo visibility (public vs private) and budget are undecided; the visibility choice changes CI cost, CodeQL availability and the GHCR quota. Decide this first.
- Free tiers are volatile; Heroku and Koyeb pages showed no free compute, and Fly describes a "Free plan" with a $5 allowance and a card, which is not a no-card free tier. Re-check before committing.
- GHCR "currently free" can change on one month's notice.
- Unconfirmed: Cloud Run unit prices; Azure Container Apps unit prices; Render paid prices; Hetzner mid-tier prices (price-adjustment page 404); Fly MPG pgvector support; license for Playwright, k6, Trivy, Kamal, Coolify (pages read did not state it; my general-knowledge guesses are marked as such); branch-protection availability for private Free repos; Aiven, Crunchy Bridge, WAL-G, Grype, SOPS, Fastlane, Play Store fee, GitHub secret scanning, OVH, test-audio licence sets (FMA legal page 404).
- Quoted instruction-like text found in pages: none that tried to direct me. One vendor line is a notice, not an order: "We recommend upgrading to v0.76.2 and redeploying container images" (Trivy release notes, S45).
- Fetch tool summaries can be wrong or truncated (several pages returned placeholders); numbers marked "derived" came from page examples, not rate tables.
- ML model licenses: not in scope of this job (no models chosen); weights licenses (commercial use) must be checked per model before use. The brief's skill rule 3 could not be applied to models for that reason.
- Audio egress and storage growth are the main unknown cost; a usage forecast is needed.
- The multi-arch decision depends on ML wheels for aarch64 (unconfirmed).

## Sources

URL · what it supported · date seen (all 2026-11-22; page publication dates mostly not shown)

- S1 https://docs.github.com/en/billing/managing-billing-for-your-products/about-billing-for-github-actions · Actions free compute, runner prices, storage limits · 2026-11-22 (undated page)
- S2 https://docs.docker.com/build/ci/github-actions/cache/ · buildx GHA cache, cache v2 requirement, registry cache · 2026-11-22
- S3 https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches · branch restrictions availability, unique job names for required checks · 2026-11-22
- S4 https://docs.docker.com/build/building/multi-stage/ · multi-stage and BuildKit stage skipping · 2026-11-22
- S5 https://docs.github.com/en/billing/managing-billing-for-your-products/about-billing-for-github-packages · GHCR free, private quotas · 2026-11-22
- S6 https://testcontainers.com/ · Python and Node.js support · 2026-11-22
- S7 https://github.com/schemathesis/schemathesis · MIT, OpenAPI/GraphQL/gRPC, GitHub Action · 2026-11-22
- S8 https://github.com/microsoft/playwright/releases · v1.65.1 latest · 2026-11-22
- S9 https://www.hetzner.com/cloud/regular-performance · Hetzner prices, traffic, backups (also https://www.hetzner.com/cloud/) · 2026-11-22
- S10 https://docs.maestro.dev/ · Maestro description and Cloud/GitHub Actions · 2026-11-22
- S11 https://github.com/wix/Detox · Detox MIT, platforms, RN versions · 2026-11-22
- S12 https://pub.dev/packages/patrol · Patrol 4.11.0 Apache-2.0 · 2026-11-22
- S13 https://github.com/grafana/k6/releases · k6 v2.4.0 · 2026-11-22
- S14 https://docs.fly.io/about/pricing · Fly Free plan, machine, volume, egress, MPG prices · 2026-11-22
- S15 https://render.com/docs/free · Render free tier limits (undated page) · 2026-11-22
- S16 https://railway.com/pricing · Railway plans and usage rates · 2026-11-22
- S17 https://www.koyeb.com/pricing · Koyeb plans, Postgres, egress · 2026-11-22
- S18 https://northflank.com/pricing · Northflank Sandbox and compute rates · 2026-11-22
- S19 https://www.heroku.com/pricing · Heroku dynos, Postgres, Key-Value · 2026-11-22
- S20 https://www.digitalocean.com/pricing/droplets · Droplet prices · 2026-11-22
- S21 https://coolify.io/docs/ · Coolify features · 2026-11-22
- S22 https://kamal-deploy.org/ · Kamal zero-downtime, accessories, v2.12.0 · 2026-11-22
- S23 https://neon.com/pricing · Neon free and paid limits, pgvector · 2026-11-22
- S24 https://supabase.com/pricing · Supabase free and Pro · 2026-11-22
- S25 https://developers.cloudflare.com/r2/pricing/ · R2 prices and free tier · 2026-11-22
- S26 https://developers.cloudflare.com/workers/platform/pricing/ · Workers free/paid, Pages Functions · 2026-11-22
- S27 https://vercel.com/pricing · Vercel Hobby and Pro · 2026-11-22
- S28 https://www.netlify.com/pricing/ · Netlify credit-based plans · 2026-11-22
- S29 https://www.backblaze.com/cloud-storage/pricing · B2 prices and egress policy · 2026-11-22
- S30 https://upstash.com/pricing/redis · Upstash Redis free and PAYG · 2026-11-22
- S31 https://aws.amazon.com/fargate/pricing/ · Fargate x86/ARM rates (derived) · 2026-11-22
- S32 https://cloud.google.com/run/pricing · page did not render; figures unconfirmed · 2026-11-22
- S33 https://azure.microsoft.com/en-us/pricing/details/container-apps/ · free grant; unit prices not rendered · 2026-11-22
- S34 https://docs.github.com/en/actions/how-tos/secure-your-work/security-harden-deployments/oidc-in-cloud-providers · OIDC deploy flow · 2026-11-22
- S35 https://www.doppler.com/pricing · Doppler Developer and Team · 2026-11-22
- S36 https://sentry.io/pricing/ · Sentry Developer and Team · 2026-11-22
- S37 https://glitchtip.com/ · GlitchTip pricing and features · 2026-11-22
- S38 https://grafana.com/pricing/ · Grafana Cloud free tier · 2026-11-22
- S39 https://pgbackrest.org/ · pgBackRest MIT, S3, v2.60.1 · 2026-11-22
- S40 https://expo.dev/pricing · EAS plans and build/update limits · 2026-11-22
- S41 https://codemagic.io/pricing/ · Codemagic free and per-minute rates · 2026-11-22
- S42 https://developer.apple.com/programs/whats-included/ · Apple Developer Program $99/year · 2026-11-22
- S43 https://docs.github.com/en/code-security/dependabot/working-with-dependabot/dependabot-options-reference · Dependabot ecosystems (partially read) · 2026-11-22
- S44 https://docs.renovatebot.com/ · Renovate AGPL-3.0, hosting options · 2026-11-22
- S45 https://github.com/aquasecurity/trivy/releases · Trivy v0.76.2 and notes · 2026-11-22
- S46 https://docs.github.com/en/code-security/code-scanning/introduction-to-code-scanning/about-code-scanning · CodeQL private-repo license · 2026-11-22
- S47 https://semgrep.dev/pricing · Semgrep free edition limits · 2026-11-22
- S48 https://render.com/docs/postgresql-creating-connecting · Render Postgres versions, limits (no prices) · 2026-11-22
