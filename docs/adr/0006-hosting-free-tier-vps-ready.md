# D-006. Hosting: free tiers first, built to move to one VPS

- Status: accepted
- Date: 2026-11-22
- Decided by: user (accepted 2026-11-22, including adding a payment card to Fly.io)
- Log: [decisions log](../decisions-log.md)

## Context

The user prefers $0 and asked how easy a later move to a VPS would be. The ML worker (1-2 GB RAM) does not fit always-on free tiers; Neon Free scales to zero after 5 minutes idle and has 100 compute-hours a month; Upstash Free has 500k commands a month.

## Decision

Hosting: start on free tiers, built to move to one small VPS later: Cloudflare Pages (web) + Cloudflare R2 (audio), Neon Free (Postgres + pgvector), Fly.io Free plan (API, and a worker woken on demand that stops when idle). Portability rules: same images everywhere, config only via env vars, storage only via the S3 API, Postgres as the job queue (no Redis), aligned Postgres/pgvector versions, own auth tables. Move to the VPS when Neon storage passes ~800 MB, compute-hours run low, the Fly bill passes $5, analysis waits grow, or real backups are needed.

## Reason

User prefers $0 first and asked how easy a later VPS move is: about half a day to a day with these rules, because web and audio never move.

## Alternatives considered

- One EUR 5-8/month Hetzner VPS from day one (same docker compose as dev and test)
- Local only for now

## Consequences

- Fly.io Free plan needs a payment card ($5/month usage allowance, at most 3 machines).
- The worker runs on demand: the API calls a wake URL after enqueueing; the worker drains the queue and exits when idle. On the VPS it simply stays on (one env var).
- Regions near each other: Fly `fra` and Neon `aws-eu-central-1` (Frankfurt), verified in the spike.
- No real backups on Neon Free (6 h history): a nightly pg_dump to R2 is part of the plan (D-028).
- The VPS migration runbook (plan.md section 15) is written and dry-run before it is needed.
- The move triggers are measured weekly by the budget check (#50): Neon storage > 800 MB, Neon compute-hours > 80 of 100, Fly bill > $5, and analysis waits growing = weekly median time from uploaded to ready above 10 minutes (number set 2026-11-22 after the docs-writer review).

## Sources

- [results/ops-researcher.md](../../results/ops-researcher.md)
- <https://fly.io/docs/about/pricing/>
- <https://neon.com/pricing>
