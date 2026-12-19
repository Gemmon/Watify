# Watify documentation

Start here. Watify is a non-commercial app for sharing and listening to music (web and Android over a FastAPI backend), built by a small team with AI coding agents for under 1,000 users on free tiers first (D-001, D-006). Repository rules are in [AGENTS.md](../AGENTS.md).

## Read in this order

1. [Product vision](product/vision.md) for the why and the user journeys.
2. [Architecture overview](architecture/overview.md) for the parts and the flows.
3. [The plan](../plan.md) and [the decisions log](decisions-log.md) for what is being built and why.
4. The document for the area you work on, listed below.

## Documentation

| Document | What it covers |
|---|---|
| [Glossary](glossary.md) | Terms used across the docs, from AAC-LC to WorkManager. |
| [Product vision](product/vision.md) | Problem, personas, value proposition, MVP scope and non-goals, closed-beta metrics, ten user journeys. |
| [Functional requirements](requirements/functional.md) | `FR-###` rows by area with priority, acceptance criteria and sources. |
| [Non-functional requirements](requirements/non-functional.md) | `NFR-###` rows: performance, cold starts, security, privacy, portability, cost, accessibility, compatibility, maintainability, observability, backups, licensing, store rules. |
| [Architecture overview](architecture/overview.md) | System context, containers, components, sequence diagrams, free-tier and VPS deployment views, cross-cutting rules. |
| [Data model](architecture/data-model.md) | ER diagram and every table from plan.md § 3 (initial design; #6 makes it match the migration). |
| [Audio pipeline](architecture/audio-pipeline.md) | `process_track` stages, the Analyzer interface, Essentia models, genre taxonomy, BPM octave handling, re-analysis, licensing and the swap path. |
| [Search](architecture/search.md) | How `GET /search` finds, ranks and filters tracks, the typo threshold, the indexes, and the 10,000-track benchmark with `EXPLAIN ANALYZE` notes (#22, D-020, D-049). |
| [API overview](api/overview.md) | Conventions (auth, problem+json, keyset pagination, idempotency, rate limits, OpenAPI clients, versioning) and the endpoint catalogue. |
| [Load test results](testing/load-results.md) | The k6 method, setup and the table of results (#44, D-064); [`infra/k6/`](../infra/k6/README.md) holds the scripts. |
| [Test strategy](testing/strategy.md) | Test layers and tools, what runs where, commands, fixtures, coverage, load tests, mobile E2E, Actions minutes (#40 keeps it in sync). |
| [Deployment](operations/deployment.md) | Free-tier topology, environments, CD pipeline, migrations, rollback, secret names, provider settings, budget check, backups, incident checklist. |
| [Local development](operations/local-dev.md) | Personal Neon branch, running the API and web without Docker, console mailer, R2 dev prefix (D-031). |
| [CI/CD setup](operations/ci-cd.md) | What runs on each push, how main deploys, the one-time owner setup (accounts and repository secrets), rollback (D-031). |
| [Analyzer versions](operations/embedding-dimensions.md) | Backfilling a new analyzer version, switching reads, and the migration pattern for a new embedding dimension (D-059). |
| [CI minutes](operations/ci-minutes.md) | Measured Actions minutes per run, and the runs that proved the path filters and the gate. |
| [Spike 001: free-tier assumptions](spikes/001-free-tier.md) | The research assumptions checked before code depends on them: essentia install and cost, Neon, Fly, R2, Procrastinate, Pages cookies, branch protection, Actions minutes (#3, #57). |
| [Legal texts](legal/terms.md) | The [terms of use](legal/terms.md), [privacy policy](legal/privacy.md) and [copyright and takedown policy](legal/copyright.md), approved by the owner (#28, D-102) as terms version `2026-12-19`; served by `GET /legal/{doc}` (#27, D-038). |
| [VPS migration](operations/vps-migration.md) | When and how to move to one Hetzner VPS (draft; #52 dry-runs it). |
| [Android app](mobile/android.md) | App architecture, Media3 playback service, WorkManager uploads, auth, generated client, store and safety checklist, testing, release flow. |
| [Android behaviour contract](mobile/android-contract.md) | What the Android app does against the API, as numbered rules; the source for its code and tests (D-068). |
| [Shared design tokens](design/tokens.md) | Colours with contrast, type, corners, spacing and icons that the web and Android share (#144). |
| [Android and web compared](design/android-web-audit.md) | Every difference between the two clients, screen by screen: kept with the reason, to fix, or for later (#144). |

Documents that later issues create (not there yet): `docs/operations/backups.md` (#51), `docs/operations/ci-minutes.md` (#45).

## Plan, decisions and issues

| Document | What it covers |
|---|---|
| [plan.md](../plan.md) | The MVP plan, sections § 1 to § 15, milestones M0 to M4, risks. |
| [AGENTS.md](../AGENTS.md) | Repository rules for people and agents: commands, how work moves, portability, licensing, UGC and migration rules. |
| [Decisions log](decisions-log.md) | Every decision D-001 to D-104 with date, reason, alternatives, who decided and status. |
| [ADR template](adr/0000-template.md) | The shape of a new decision record. |
| [Issue split](plan/issues.md) | The 53 issues approved for publishing on GitHub, with `Done when`, dependencies and worker suggestions. |
| [Upload split](plan/uploads-split.md) | Faster uploads that continue away from the upload page (D-081, D-082), approved for local implementation. |
| [ROSTER.md](../ROSTER.md) | Roster of delegated research and writing jobs (D-011). |
| [split-plan skill](../.agents/skills/split-plan/SKILL.md) | How a plan becomes reviewed issues (D-008, D-011). |
| [rook-loop skill](../.agents/skills/rook-loop/SKILL.md) | Recall from earlier agent sessions, and the done-check behind `./verify`. |
| [hands skill](../.agents/skills/hands/SKILL.md) | Building or changing a tool an agent calls: TOOL.md contract first, then a check of the running tool. |
| [crew skill](../.agents/skills/crew/SKILL.md) | Handing jobs to other agents and answering from what they bring back. |
| [keep skill](../.agents/skills/keep/SKILL.md) | Keeping findings that must outlast a session in KEEP.md. |
| [read skill](../.agents/skills/read/SKILL.md) | Reading an API contract before calling it, and other read-before-acting checks. |
| [rig skill](../.agents/skills/rig/SKILL.md) | Setting up a repo for agent work across Claude Code, Codex and Cursor. |
| [ask skill](../.agents/skills/ask/SKILL.md) | Issues held for a person (needs-human): one question to whoever decides, then intent and acceptance from the answer. |
| [capture skill](../.agents/skills/capture/SKILL.md) | Turning a folder of mixed files into one cited requirements list. |

### Decision records

| ADR | Decision |
|---|---|
| [D-001](adr/0001-project-context.md) | Small-team MVP for under 1k users and 10k tracks, free-first budget. |
| [D-002](adr/0002-backend-python-fastapi.md) | Backend in Python with FastAPI. |
| [D-003](adr/0003-web-react-vite-spa.md) | Web as a React + Vite single-page app. |
| [D-004](adr/0004-mobile-android-kotlin.md) | Android first, native Kotlin + Compose + Media3; iOS later. |
| [D-005](adr/0005-audio-ml-non-commercial-essentia.md) | Non-commercial MVP with Essentia models behind a pluggable analyzer. |
| [D-006](adr/0006-hosting-free-tier-vps-ready.md) | Free tiers first (Pages, R2, Neon, Fly), portable to one VPS, with move triggers. |
| [D-007](adr/0007-private-repository.md) | The GitHub repository stays private, with the CI consequences. |
| [D-008](adr/0008-issues-on-github.md) | Issues live in GitHub issues after the split is approved. |
| [D-009](adr/0009-mvp-scope.md) | MVP scope including likes, playlists, follows and comments. |
| [D-010](adr/0010-sign-in-methods.md) | Sign-in with email and password and with Google. |
| [D-011](adr/0011-working-process.md) | Working process: AGENTS.md, shared skills, reviewed splits, one worker per issue, `./verify`. |
| [D-012](adr/0012-monorepo-layout.md) | One monorepo: `backend/`, `web/`, `android/`, `infra/`, `docs/`. |
| [D-013](adr/0013-python-toolchain.md) | Python 3.14 toolchain and libraries. |
| [D-014](adr/0014-postgres-pgvector.md) | PostgreSQL with pgvector, pg_trgm, unaccent, citext. |
| [D-015](adr/0015-postgres-job-queue-on-demand-worker.md) | Job queue in Postgres, worker woken on demand. |
| [D-016](adr/0016-object-storage-r2.md) | Cloudflare R2 in production, SeaweedFS locally. |
| [D-017](adr/0017-direct-upload-presigned-put.md) | Direct uploads with one presigned PUT, validated afterwards. |
| [D-018](adr/0018-audio-delivery-progressive-aac.md) | Progressive AAC delivery with presigned URLs and Range requests. |
| [D-019](adr/0019-duplicate-and-copyright-detection.md) | Duplicate detection with Chromaprint plus AcoustID lookup (superseded by D-062). |
| [D-020](adr/0020-search-postgres-fts.md) | Search with Postgres full-text search and trigram fuzziness. |
| [D-021](adr/0021-recommendations-content-first.md) | Content-embedding recommendations first, collaborative filtering later. |
| [D-022](adr/0022-auth-tokens.md) | Short JWT access token, rotating refresh token. |
| [D-023](adr/0023-same-origin-api-proxy.md) | Same-origin API proxy through a Pages Function. |
| [D-024](adr/0024-web-stack-details.md) | Web stack details. |
| [D-025](adr/0025-android-stack-details.md) | Android stack details. |
| [D-026](adr/0026-test-strategy-docker.md) | Test strategy: everything runs in Docker. |
| [D-027](adr/0027-ci-cd-github-actions.md) | CI/CD on GitHub Actions with a free-tier deploy. |
| [D-028](adr/0028-observability-and-backups.md) | Observability, budget checks and backups. |
| [D-029](adr/0029-moderation-baseline.md) | Moderation and legal baseline for user-generated content. |
| [D-030](adr/0030-docker-compose-commands.md) | Project commands run through docker compose (superseded by D-031). |
| [D-031](adr/0031-push-to-deploy-without-local-docker.md) | Push to deploy; no Docker on developer machines. |
| [D-032](adr/0032-no-branch-protection-on-free.md) | No branch protection while the repository is private on GitHub Free; merge only on a green `ci-gate`. |
| [D-033](adr/0033-schema-conventions.md) | Schema conventions: PostgreSQL 18 `uuidv7()` ids, text + check constraints, default names, `halfvec(1280)`, hand-written migrations checked against the data-model doc. |
| [D-034](adr/0034-email-password-account-details.md) | Email and password account details: registration, verification, tokens, rate limits, password rules. |
| [D-035](adr/0035-procrastinate-queue-details.md) | Procrastinate queue details: copied schema, after-commit wake, retries, idle exit, dead-worker recovery. |
| [D-036](adr/0036-gmail-smtp-for-closed-beta.md) | Gmail SMTP sends account email during the closed beta; a domain and Resend later. |
| [D-037](adr/0037-upload-api-and-track-states.md) | Upload API and track states: draft and presigned PUTs, checks at completion, transition table, processing hook, rolling daily quota, stale drafts, visibility filter. |
| [D-038](adr/0038-legal-texts-versioning.md) | Legal texts ship with the API and are published as terms versions; `GET /legal/{doc}`, `POST /me/terms`. |
| [D-039](adr/0039-web-skeleton-and-auth-screens.md) | Web skeleton: TanStack Router and Query, Tailwind and shadcn/ui, generated API client, access token in memory with one shared silent refresh. |
| [D-040](adr/0040-ci-trigger-and-gate-rules.md) | CI triggers on push only; `ci-gate` always runs, skipped jobs do not count, and it is the one check to require. |
| [D-041](adr/0041-transcoder-and-stream-details.md) | Transcoder and stream details: ffprobe rejections, stereo two-pass linear loudnorm, peaks from the stream, WebP covers, requeue and original-deletion jobs, `GET /tracks/{id}/stream`. |
| [D-042](adr/0042-likes-and-listen-events.md) | Likes and listen events: idempotent likes, batched `start`/`end` events keyed by `client_event_id`, a nightly close, roll-up and stats job. |
| [D-043](adr/0043-moderation-queue-and-visibility.md) | Reports, blocks, moderation queue and actions, strikes and upload ban, admin CLI; one visibility condition per content kind. |
| [D-044](adr/0044-security-scanning.md) | Dependabot, gitleaks, Semgrep Free and Trivy run on every push, and `ci-gate` needs them all. |
| [D-045](adr/0045-analyzer-interface-and-essentia-analyzer.md) | Analyzer interface and registry; Essentia in a platform-marked uv group; models pinned by SHA-256 and self-tested at image build; BPM, genre and loudness rules. |
| [D-046](adr/0046-web-player-listen-flush-and-e2e.md) | Web player: listen events flushed on `pagehide` with a keepalive fetch that carries the bearer token; the player e2e runs in Chrome. |
| [D-047](adr/0047-worker-on-fly-flycast-and-cron.md) | Worker on Fly: 1 GB machine behind Flycast only, created and deployed by the workflow after the API, skipped with a notice while the org token or R2 secrets are missing; secrets staged from GitHub; `/internal/cron` called every six hours. |
| [D-049](adr/0049-search-endpoint-ranking-and-filters.md) | Search endpoint: tracks from the union of word, title-typo and artist-typo matches, tiered relevance, filters on the effective genre, BPM and key, published public tracks only, users section on the first page; unaccented trigram indexes. |
| [D-050](adr/0050-more-like-this-knn-mmr.md) | More like this: filtered HNSW kNN with iterative scans, MMR and a two-per-uploader cap in Python; clustered synthetic embeddings in the seed; recall and p95 benchmark in CI. |
| [D-051](adr/0051-analysis-decoupled-from-readiness.md) | Analysis decoupled from readiness: a track is ready and publishable after transcoding and peaks; `tracks.analyze_track` runs as its own job with its own retries, records failures per version without touching the track, and `analysis_status` tells clients when results arrive. |
| [D-052](adr/0052-playlists.md) | Playlists: owner-only changes behind accepted terms, contiguous positions kept in one locked transaction, public or private, hidden tracks left out of the listing, moderator-removed playlists frozen. |
| [D-053](adr/0053-follows-and-new-uploads-feed.md) | Follows and the new-uploads feed: idempotent follow, visibility-filtered lists, keyset feed by `published_at`, no migration. |
| [D-054](adr/0054-comments-api-and-word-filter.md) | Comments: one reply level, soft delete by author or track owner, configurable whole-word filter, in-memory rate limit, reports and blocks reuse D-043. |
| [D-055](adr/0055-genre-bpm-browse-and-overrides.md) | Genre and BPM browse: uploader corrections merged into `track_overrides` (no migration) with double/half, the 15-genre tree, BPM buckets and the filtered track list on search's effective-value SQL. |
| [D-056](adr/0056-docker-compose-optional-local-setup.md) | Docker Compose as an optional local setup: shared base plus development override, placeholder `.env.compose`, a path-filtered CI check that uploads a fixture until it is ready and analysed; amends D-031. |
| [D-057](adr/0057-ci-minutes-and-verified-merges.md) | Fewer billed CI minutes: one light `prepare` job with the filters and the scans, images and benchmarks only when their paths change and on main, cancelled superseded branch runs, and verified merges on main that skip what the branch run passed; amends D-040. |
| [D-058](adr/0058-for-you-taste-impressions-offline-evaluation.md) | For you: onboarding genres, a recency-weighted taste vector refreshed by coalesced jobs and nightly, three shelves blended and diversified with MMR, impressions with clicks through the listen source, and a synthetic hit-rate@10 evaluation against popularity in CI. |
| [D-059](adr/0059-profile-account-deletion-and-export.md) | Profile, account deletion and data export: password-confirmed email and password changes, `DELETE /me` closes the account and a job deletes objects, rows and the user last (listen events anonymised, `banned_identities` for strikes and bans), reported content kept hidden for moderators on a tombstone account for at most 90 days, a synchronous JSON export with the listening history, static data for the public deletion page; no migration. |
| [D-060](adr/0060-analysis-backfill-and-version-reads.md) | Analysis backfill from streams, one version-aware read module, embeddings keyed by (track, version); new-dimension pattern in [embedding-dimensions](operations/embedding-dimensions.md). |
| [D-061](adr/0061-for-you-anchor-tracks.md) | For you also searches around the latest liked and completed tracks (amends D-058); the offline evaluation runs 500 listeners |
| [D-062](adr/0062-no-duplicate-check.md) | No duplicate or known-recording check on upload (supersedes D-019) |
| [D-063](adr/0063-contract-checks-in-ci.md) | API contract checks in CI: Schemathesis inside `web-e2e`, oasdiff against main inside `prepare` |
| [D-064](adr/0064-k6-load-test-workflow.md) | The k6 load test runs in a manual workflow on the API started in the job |
| [D-065](adr/0065-web-look-from-watsound.md) | The web client takes its look from WatSound |
| [D-066](adr/0066-folded-search-filters.md) | Search filters fold away and show as chips |
| [D-067](adr/0067-one-tempo-slider.md) | One tempo slider that looks 10 BPM to both sides |
| [D-068](adr/0068-android-from-watsound.md) | The Android app starts from WatSound's, moved to the Watify API; manual DI and hand-written fakes (amends D-025) |
| [D-069](adr/0069-listening-history.md) | Listening history from the listen events: one entry per start, repeats in a row folded, 180 days, read only |
| [D-070](adr/0070-android-top-bar-navigation.md) | Android: main screens have the menu only, profiles a back arrow only |
| [D-072](adr/0072-limiter-sound.md) | Loudness by one gain and a limiter (amends D-018, D-041, D-081) |
| [D-074](adr/0074-worker-looks-for-arrived-uploads.md) | The worker looks for uploads that have arrived |
| [D-075](adr/0075-edit-renew-and-discard-uploads.md) | Editing a track, renewing an upload and discarding a draft |
| [D-076](adr/0076-multipart-uploads.md) | Resumable multipart uploads over S3. |
| [D-077](adr/0077-web-upload-manager.md) | Send audio on pick and keep uploads running across web routes. |
| [D-078](adr/0078-resume-web-uploads.md) | Resume submitted web uploads from a local browser copy. |
| [D-079](adr/0079-ci-minutes-under-1000.md) | CI and deploy run the changed parts, with weekly CI, daily Cron and monthly Dependabot. |
| [D-080](adr/0080-several-uploads-at-once.md) | Several files in one web upload, two at a time, with the remaining quota shown. |
| [D-081](adr/0081-faster-processing.md) | Faster processing: one measuring decode, uploads before analysis (amends D-041) |
| [D-082](adr/0082-uploads-finish-without-the-page.md) | Uploads finish and publish without the page |
| [D-083](adr/0083-user-management.md) | User management and timed suspensions (amends D-029, D-043) |
| [D-084](adr/0084-track-stats.md) | Public like and play counts on tracks (amends D-042) |
| [D-085](adr/0085-playback-speed.md) | Playback speed for every track, 0.5× to 2× in pitch, with the tempo heard |
| [D-086](adr/0086-like-in-the-player-queue-on-the-player-screen.md) | The heart with the player controls; on Android the queue on the player screen |
| [D-087](adr/0087-playlist-expansion.md) | Link-only playlists, reordering, sharing a link and the playlist's colour (amends D-052) |
| [D-088](adr/0088-owners-delete-tracks-and-change-covers.md) | Owners delete tracks and change covers after upload |
| [D-089](adr/0089-shared-visual-language.md) | One visual language for the web and Android (amends D-065, D-068, D-087) |
| [D-090](adr/0090-temporary-originals-and-audio-compression.md) | Shorter original retention, source-aware stream bitrate and lossless web upload preparation |
| [D-091](adr/0091-interface-languages.md) | Interface languages: English, Polish, French, German and Spanish on web, Android and emails |
| [D-092](adr/0092-android-queue-order-like-playlists.md) | The Android queue is reordered like a playlist (amends D-086) |
| [D-093](adr/0093-cover-from-the-audio-file.md) | The cover inside an audio file is found by the client and shown before the upload |
| [D-094](adr/0094-moderation-tools-web-only.md) | Moderator and admin tools stay on the web; Android keeps reporting, blocking and what users see |
| [D-095](adr/0095-upload-state-on-the-menu-entry.md) | A change in the web uploads rings the "Upload" menu entry; no bar above the player (amends D-077) |
| [D-096](adr/0096-android-distribution-from-the-website.md) | The Android app is downloaded from the website, not from Google Play (supersedes the distribution part of D-025 and D-027) |
| [D-098](adr/0098-search-as-you-type.md) | Search shows results while the user types, on the web and on Android |
| [D-099](adr/0099-track-edit-panel-and-no-style.md) | Track editing on the web is a right-hand panel, and "no style" is a correction |
| [D-100](adr/0100-google-sign-in-rollout.md) | Google sign-in: consent screen in Testing until the beta, one Android client per developer debug keystore, takeover as D-010 |
| [D-101](adr/0101-google-email-authority.md) | Google sign-in matches by email only when Google runs the mailbox (Gmail, or a Workspace `hd` equal to the email's domain); otherwise 403 unless the identity is already linked |
| [D-102](adr/0102-approved-legal-texts.md) | The owner approved the legal texts without a lawyer's review; they ship as terms version `2026-12-19` |
| [D-103](adr/0103-agpl-and-third-party-notices.md) | Licensing review (#29): non-commercial, whole repository AGPL-3.0-or-later, Essentia models stay non-commercial; source link and Licenses page in the apps |
| [D-104](adr/0104-google-sign-in-production.md) | Google sign-in opens to every Google account: consent screen In production, ahead of the beta (amends D-100) |

Superseded: D-019 by D-062, D-030 by D-031. D-071 (Expo) was withdrawn on 2026-12-16; the Android app stays Kotlin.

## Research

| Document | What it covers |
|---|---|
| [Stack research](../results/stack-researcher.md) | Backend, uploads, delivery, storage, database, search, auth, jobs, recommendations, web frontend options with sources. |
| [Audio-ML research](../results/audio-ml-researcher.md) | Tempo, genre, embeddings, duplicate detection and vector storage options with licences. |
| [Ops research](../results/ops-researcher.md) | CI, containers, tests, hosting prices, CD, observability, backups, security tooling. |
| [Mobile research](../results/mobile-researcher.md) | Mobile frameworks, audio libraries, store rules and the store requirements checklist. |

Facts the research marked "unconfirmed" stay marked unconfirmed in these docs; the spike (#3) resolves most of them.

## How docs are kept current

- **A pull request that changes behaviour updates the doc that describes it** in the same pull request: requirements, the API catalogue, the data model, the pipeline or the runbooks.
- **A new decision** about how Watify is built gets an ADR in `docs/adr/` (copy the [template](adr/0000-template.md)) and a row in the [decisions log](decisions-log.md) with its reason, in the same pull request ([AGENTS.md](../AGENTS.md)). Docs then cite the new `D-xxx`.
- **Every API change** regenerates `backend/openapi.json` and both clients; update [the API overview](api/overview.md) when an endpoint is added, removed or changes its auth.
- **Issues that own a document**: #6 makes [the data model](architecture/data-model.md) match the real migration, #40 keeps [the test strategy](testing/strategy.md) in sync, #47 adds the tested rollback steps to [deployment](operations/deployment.md), #52 replaces the [VPS runbook](operations/vps-migration.md) draft with the dry-run result.
- **Requirement IDs never change.** A dropped requirement becomes `Won't` with the reason in its acceptance criterion; new ones take the next free number.
- **Open questions** at the end of each document are the backlog for decisions; when one is decided, the answer moves into the text with its `D-xxx`.
- A finished plan moves to `docs/plan/done/` ([AGENTS.md](../AGENTS.md)).
