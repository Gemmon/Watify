receipt: sha256 028970a4b7a75c99cbd0009b8180c85c6905c36d428801550d049c63515775de

# Watify: application stack options (research date 2026-11-22)

Conventions. "[S#]" points to the Sources list. "Unconfirmed" means I could not confirm it from a fetched page; the right-hand column or text says what I tried. Most GitHub pages were fetched in a form without a Releases section, so latest-version numbers are given only where a page showed one; otherwise "version not shown". No prompt-injection orders were found in any page read.

## Summary

- Biggest 2026 change: the MinIO community repo was archived on 2026-04-25 and is "no longer maintained", source-only, no prebuilt images [S1]. Do not use it for dev/test; use Garage or SeaweedFS (Apache-2.0) [S10] or a real R2/S3 bucket. LocalStack's open repo was archived 2026-03-23 [S11].
- Storage: Cloudflare R2 has zero egress fees, $0.015/GB-month, 10 GB free [S2]; best fit for an audio-streaming app on all three budgets. B2 is $6.95/TB-month with egress free up to 3x stored data [S3].
- Upload: browser direct to object storage via presigned multipart URLs (S3 limits: 5 MiB-5 GiB parts, 10,000 parts [S29]); R2 presigned URLs support PUT/GET but not POST forms [S30]. Use tus only if you need resumability across sessions without storage-native multipart.
- Delivery: for music, progressive MP3/AAC/Opus with range requests through a CDN is simplest; HLS adds value for adaptive bitrate and DRM-lite. Apple's HLS spec lists AAC/FLAC/ALAC but not Opus [S36].
- DB: PostgreSQL 18 (18.7) or 19 (released 2026-11-19) [S4]; pgvector 0.8.7 (HNSW/IVFFlat, up to 2,000 indexed dims) [S5]. One Postgres can cover relational data, text search, and embeddings at this scale.
- Search: start with Postgres FTS + pg_trgm; add Meilisearch (MIT core) or Typesense (GPL-3.0 server) when typo tolerance and facets matter [S12][S13].
- Auth: framework-native sessions/JWT is cheapest; hosted free tiers: Clerk 50k MRU [S15], Supabase 50k MAU [S16], Firebase 50k MAU [S18], Auth0 25k MAU (and about $700/month at 10k on B2C Essentials) [S17].
- Jobs: Python team: Celery 5.7.0 (BSD-3) [S20] or Taskiq (MIT, async) [S21]; arq is in maintenance-only mode [S22]. TypeScript API plus Python workers: BullMQ has a Python client [S23] or use a Postgres/Redis-neutral broker such as Celery with Redis/RabbitMQ.
- Redis licensing: Redis 8 adds AGPLv3 as an option (since 2025-05-01) [S7]; Valkey is BSD-3-Clause under the Linux Foundation [S8].
- Audio ML licensing trap: Essentia code is AGPL-3.0 and the MTG pretrained models are CC BY-NC-SA 4.0 (non-commercial) unless a proprietary license is requested [S33][S34]. Commercial use of those weights is not allowed under the public license.
- Recommendation of shape: modular monolith API + Python worker pool + Postgres + R2 + CDN; Next.js (or SPA) web; React Native/Expo-class mobile (mobile framework was not in the research scope).

## 1. Backend API framework

Stated criteria: auth, large uploads, OpenAPI, background jobs, async I/O, testing, hiring.

| Option | License / version seen | Pros | Cons | Maturity |
|---|---|---|---|---|
| FastAPI (Python) | MIT [S24]; version not shown on page | Automatic OpenAPI + Swagger/ReDoc, Pydantic validation, shares language with audio workers [S24] | Auth is bring-your-own; Python concurrency needs care | High, very widely used |
| NestJS (TS) | MIT [S25]; version not shown | Modules + DI, first-party packages for auth, queues, OpenAPI, file storage, WebSockets [S25]; runs on Express or Fastify | Heavier, opinionated | High |
| Hono (TS) | MIT [S26]; version not shown | Runs on Node, Bun, Deno, Workers, Lambda [S26] | OpenAPI not mentioned on the page I read (unconfirmed; tried repo README) | Growing |
| Fastify (TS) | Not fetched; unconfirmed | Used by NestJS as an adapter [S25] | No dedicated source gathered | n/a |
| Spring Boot (Kotlin/Java) | Unconfirmed: no source fetched | - | - | - |
| ASP.NET Core | Unconfirmed: no source fetched | - | - | - |
| Go | Unconfirmed: no source fetched | - | - | - |

Cost: all of the above are free code licenses; hosting cost is the same order for each. Spring Boot, ASP.NET Core and Go were not researched with sources; I do not make claims about them. If the team already has those skills, treat them as acceptable and verify separately.

Recommendation, Python-centric: FastAPI, with workers in the same repo/language (reuse of models and libraries for audio analysis). TypeScript-centric: NestJS if the team likes structure, Hono/Fastify if it wants minimal; keep audio analysis as separate Python workers. Would change if: the team has a strong JVM/.NET/Go background (then pick that and keep Python only for workers), or hosting is edge-only (Hono).

## 2. Uploads of large audio files

| Approach | Facts | Pros | Cons |
|---|---|---|---|
| Presigned multipart direct to object storage | S3: 5 MiB-5 GiB parts, up to 10,000 parts, 48.8 TiB max object [S29]; incomplete uploads keep billing until aborted, add a lifecycle rule [S28]. R2: presigned GET/HEAD/PUT/DELETE, expiry 1 s-7 days, no POST, no custom domains [S30] | Bytes bypass API server, cheap, scalable | Client must manage parts and retries; need completion callback or event |
| tus resumable protocol | Protocol v1.0.0 dated 2016-03-25; HEAD to get offset, PATCH to continue; creation and concatenation extensions [S27]; S3 backends not covered by the spec page (unconfirmed) | Cross-client libraries, resumes after app restart | Needs a tus server (extra component) or proxying bytes |
| Through the API | Not separately sourced | Simplest; easy validation | API pays bandwidth and memory; timeouts |

Validation (all approaches): sniff real file type server-side after upload (magic bytes, e.g. via ffprobe in the worker), enforce max size at presign time via content-length conditions where supported, and enforce max duration in the worker, then quarantine or delete. I did not fetch a source for specific sniffing libraries; unconfirmed.

Recommendation, Python or TypeScript: presigned multipart direct upload, with an "upload registered, then worker validates with ffprobe" state machine. Would change if: you need pause/resume across app restarts with a polished client library quickly (use tus, e.g. via a tus server writing to the bucket), or if you are on a storage without good presign support.

## 3. Audio delivery

| Option | Facts | Pros | Cons |
|---|---|---|---|
| Progressive MP3/AAC/Opus + HTTP range via CDN | CloudFront signed URLs validate the expiry at request time; Range GETs after expiry fail [S32] | Simplest; one object per track; cache-friendly | No adaptive bitrate; seeking depends on range support |
| HLS (fMP4 or packed AAC) | Apple spec: target segment duration 6 s; stereo AAC must be provided; AAC-LC, HE-AAC, ALAC, FLAC supported; Opus not listed; stereo ladder 32-160 kbit/s [S36] | Adaptive bitrate, robust on mobile | More files, signing needs cookies or tokenised playlists; more complexity |
| DASH | Not researched (unconfirmed) | - | - |

Transcoding ladder with ffmpeg: for example AAC-LC 64/128/256 kbit/s (within Apple's 32-160 range for the lower two) plus the original lossless kept private; exact ladder is a design choice, not a sourced fact. Loudness normalisation (EBU R128): ffmpeg `loudnorm` filter documents EBU R128 handling, but the fetched page truncated before that section, so parameters (I, TP, LRA, two-pass) are unconfirmed here [S35]. Apple asks for loudness metadata in fMP4 (`ludt` box) [S36]. Waveform peaks: BBC `audiowaveform` generates JSON or binary peaks from MP3/WAV/FLAC/Ogg/Opus; license GPL-3.0; development moved to Codeberg [S31]. Signed URLs: CloudFront supports canned/custom policies, RSA 2048 or ECDSA 256 keys [S32]; R2 presigned URLs are S3-domain only, custom-domain auth needs WAF HMAC on a Pro plan or above [S30].

Recommendation, Python or TypeScript: ship progressive AAC (and optionally Opus for web) with range requests through a CDN, short-lived signed URLs, peaks JSON generated by the worker. Add HLS later if data shows buffering problems. Would change if: you need adaptive bitrate for poor mobile networks from day one, or content protection beyond signed URLs.

## 4. Object storage

| Option | License | Price (page date) | Pros | Cons |
|---|---|---|---|---|
| Cloudflare R2 | Service | Storage $0.015/GB-month; Class A $4.50/M; Class B $0.36/M; egress free; free tier 10 GB, 1M Class A, 10M Class B per month [S2] (page undated) | No egress fees | Presigned URLs restricted (no POST, no custom domains) [S30] |
| Backblaze B2 | Service | $6.95/TB-month; egress free up to 3x stored, then $0.01/GB; free to Cloudflare, Fastly, bunny.net etc.; Class A/B/C free; first 10 GB free [S3] (page undated) | Cheapest storage; free CDN egress | Fewer features |
| AWS S3 | Service | New accounts (since 2025-07-15) get up to $200 credits, 6-month free plan; first 100 GB/month egress free; example $0.09/GB egress in Ireland; Standard storage rate not extractable from the page [S9] | Most features | Egress cost dominates audio streaming |
| MinIO community | AGPL-3.0 [S1] | Free | Was the default for local dev | Repo archived 2026-04-25, "no longer maintained", source-only, no prebuilt image documented; AIStor Free/Enterprise are separate products [S1] |
| Garage | License not stated on the page I read (unconfirmed; tried homepage) | Free | Lightweight, S3 API, multi-site [S10] | Not researched for presign/multipart specifics |
| SeaweedFS | Apache-2.0 [S10b] | Free | S3 gateway with multipart, presigned URLs, versioning, lifecycle, CORS [S10b] | Version not shown |
| LocalStack | Apache-2.0 repo, archived 2026-03-23; consolidation into a single image; free "Hobby" plan is non-commercial [S11] | Free/paid | Emulates many AWS services | Open repo archived; commercial use needs a paid plan |

Recommendation, Python or TypeScript: R2 for production on all budgets (egress free; at the $0 tier 10 GB lasts a handful of albums; at $25/month you get over 1.5 TB of storage budget on storage alone at $0.015/GB, arithmetic from [S2]). Dev/test: SeaweedFS or Garage in Docker, or a dedicated dev R2 bucket. Would change if: you need S3 features R2 lacks, or want cheapest cold storage (B2 behind Cloudflare).

## 5. Database

| Option | Facts | Pros | Cons |
|---|---|---|---|
| PostgreSQL | Supported majors 15-19; 19.0 released 2026-11-19; 18.7 latest minor of 18; 17.12; 16.16; 15.20; v14 final release 2026-11-12; 5-year support [S4] | Rows + FTS + vectors in one engine | Needs ops at scale |
| pgvector | 0.8.7; HNSW and IVFFlat; indexed vector up to 2,000 dims, halfvec 4,000, storage up to 16,000; supports Postgres 13+; Docker tags pg15-pg19 [S5]; license named in LICENSE file, not on page (unconfirmed) | Embeddings in same DB | Index memory for large catalogs |
| pg_trgm, unaccent, citext | Postgres contrib extensions; not separately fetched (unconfirmed here) | Typo-tolerant LIKE, accent-insensitive search | - |
| Alternatives (MySQL, MongoDB etc.) | Not researched | - | - |

Migrations: Alembic is MIT, part of the SQLAlchemy project, active repo [S37]; Drizzle ORM is Apache-2.0 with drizzle-kit migrations [S38]; Prisma is Apache-2.0, Prisma 8 is a release candidate (final expected in 4-8 weeks from the page), pgvector via an extension package [S39]. Flyway: unconfirmed (not fetched).

Recommendation, Python: PostgreSQL 18 (or 19 once managed hosts offer it) + SQLAlchemy + Alembic. TypeScript: PostgreSQL 18 + Drizzle (SQL-close, Apache-2.0) or Prisma (beware the 7-to-8 transition). Would change if: managed host lags on versions (use 17), or catalog exceeds what a single instance holds for vector indexes.

## 6. Search

| Option | License | Facets / typo / vector | Ops cost | Notes |
|---|---|---|---|---|
| Postgres FTS + pg_trgm | PostgreSQL license (extension docs not fetched; unconfirmed) | FTS and trigram; facets via SQL | None extra | Good to first tens of thousands of tracks |
| Meilisearch | Community MIT; Enterprise BUSL-1.1 and not allowed in production without commercial agreement [S12] | Typo tolerance, filters/facets, hybrid semantic + full-text (docs path marked experimental) [S12] | One more service | Simple to run |
| Typesense | Server GPL-3.0, client libs Apache [S13] | Typo tolerance, facets, vector + hybrid; in-memory (about 165 MB for 1M short titles) [S13] | RAM-bound | Fast; GPL matters if you modify and distribute |
| ParadeDB (pg_search) | Community AGPL-3.0, Enterprise commercial [S14] | BM25, facets, vector and hybrid inside Postgres [S14]; Postgres versions not stated on page | Extension install; managed hosts may not allow it | Keeps one datastore |
| OpenSearch / Elasticsearch | Unconfirmed: not fetched | - | - | - |

Recommendation, Python or TypeScript (same): start with Postgres FTS + pg_trgm (+ pgvector for similar-track); introduce Meilisearch when typo tolerance, genre/BPM facets and latency demands appear. Would change if: you want BM25 inside Postgres and your host allows extensions (ParadeDB, AGPL implications reviewed), or the catalog needs very large scale (OpenSearch, not researched).

## 7. Authentication

| Option | Free tier / price (page date) | Pros | Cons |
|---|---|---|---|
| Framework-native (sessions/JWT) | Free | No vendor, full control; Google/Apple via OIDC libraries | You own security, password reset, email |
| Keycloak | Apache-2.0 [S19] | Mature self-hosted IdP | Heavy ops (JVM) |
| Zitadel | AGPL-3.0 with Apache/MIT exceptions per directory; cloud pay-as-you-go, free start [S19b] | Modern, multi-tenant | AGPL obligations |
| Authentik, Ory | Unconfirmed: authentik page returned 404, Ory not fetched | - | - |
| Clerk | Hobby 50,000 monthly retained users; Pro $25/month (annual $20); beyond 50k $0.02/MRU for 50,001-100,000 [S15] | Fast integration, prebuilt UI | Vendor lock-in |
| Supabase Auth | Free 50,000 MAU; Pro from $25/month with 100,000 MAU then $0.00325/MAU; free projects pause after 1 week inactivity [S16] | Bundled with Postgres | Pausing on free tier |
| Firebase Auth | Spark 50K MAU free; Blaze beyond at Google Cloud Identity Platform rates (per-MAU price not on page); phone auth billed per SMS [S18] | Good mobile SDKs | Google dependency |
| Auth0 | Free 25,000 MAU; B2C Essentials $700/month and Professional $1,600/month at 10,000 MAU [S17] | Mature | Expensive at 10k users |

At 10,000 users: Clerk, Supabase and Firebase stay at $0 on free tiers (Clerk Pro needed only above 50k MRU [S15]); Auth0 free tier covers 25,000 MAU but the paid-plan quote at 10k MAU is $700/month, which applies when you need paid features [S17]. Google/Apple sign-in and PKCE for mobile were not separately sourced; unconfirmed here (general practice: use the authorization-code flow with PKCE via the system browser).

Recommendation, Python: framework-native auth with a vetted library for sessions plus Google/Apple OIDC, or Supabase Auth if using Supabase Postgres. TypeScript: same, or Clerk for speed. Would change if: you need enterprise SSO (Keycloak/Zitadel) or no appetite for owning password security (hosted).

## 8. Background jobs and queues

| Option | License / version | Facts | Pros | Cons |
|---|---|---|---|---|
| Celery | BSD-3-Clause; 5.7.0; Python 3.11+; RabbitMQ and Redis feature complete; SQS and Pub/Sub also [S20] | Mature | Rich features, retries, canvas | Sync-first, heavier |
| Taskiq | MIT [S21]; version not shown | Full async, FastAPI integration, brokers NATS/Redis/RabbitMQ/Kafka | Async-native | Smaller community |
| arq | MIT; "maintenance only mode" [S22] | Redis-based async | Simple | Avoid for new projects |
| Dramatiq, RQ | Unconfirmed: not fetched | - | - | - |
| BullMQ (TS) | MIT; based on Redis or PostgreSQL; Python, Elixir, PHP clients; works with Valkey via Glide, Dragonfly compatible [S23] | TS-first | Cross-language option | Python client feature parity not verified |
| Redis / Valkey | Redis 8: AGPLv3 option added, SSPL since March 2024 [S7]; Valkey BSD-3-Clause under LF Projects [S8] | - | - | Redis AGPL/SSPL implications |

Recommendation, Python: Celery (or Taskiq if the API is async FastAPI) on Valkey or RabbitMQ. TypeScript: BullMQ for TS jobs; for TS API handing jobs to Python workers, either use BullMQ's Python worker or a language-neutral broker (RabbitMQ/SQS) with a small message contract (JSON: track_id, storage_key, job_type). Would change if: you want fewer moving parts (BullMQ on PostgreSQL per [S23], or a Postgres-backed queue; not researched in depth).

## 9. Recommendations

| Approach | Facts and licensing | Pros | Cons |
|---|---|---|---|
| Content-based on audio embeddings | Essentia code AGPL-3.0 [S33]; MTG models CC BY-NC-SA 4.0 (non-commercial) or proprietary on request; includes Discogs-EffNet embeddings and genre classifiers [S34]; TempoCNN license unconfirmed (page truncated) | Solves cold start for new tracks | Weights not usable commercially under the public license |
| Collaborative filtering (implicit) | MIT; ALS, BPR, LMF, item-item KNN; CUDA kernels for ALS/BPR [S40]; maintenance status not stated | Strong signal from listens | Cold start, needs data volume |
| Hybrid | Combination | Best quality | Complexity |

Events to record (design advice, not from a source): play start, play end with seconds listened and completion %, skip with position, like/unlike, add-to-playlist, search click, timestamp, context (playlist, radio, search). Batch versus online: start with nightly batch (ALS/embedding nearest neighbours stored in Postgres/pgvector), add online re-ranking later. Cold start: new users get genre/BPM-popular lists and onboarding picks; new tracks get embedding-nearest neighbours.

Recommendation, Python: ALS/BPR via `implicit` plus pgvector similarity; for embeddings use a model whose weights are commercially licensed (verify before use) or train your own. TypeScript: same, as a Python service; the TS API only reads precomputed results. Would change if: commercial licensing of MTG models is purchased (then use Essentia models) or the app stays non-commercial.

## 10. Web frontend

| Option | Facts | Pros | Cons |
|---|---|---|---|
| Next.js | App Router layouts "preserve state, remain interactive, and do not rerender" on navigation (doc updated 2026-08-25) [S41]; license/version not on fetched page (unconfirmed; GitHub fetch 404) | SSR/SEO for track pages, persistent player in root layout | Framework complexity |
| React + Vite SPA | Not fetched | Simplest persistent player | Weak SEO unless prerendered |
| SvelteKit | MIT [S42]; version not shown | Light, SSR | Smaller ecosystem |
| Nuxt, Angular | Unconfirmed: not researched | - | - |

Typed client from OpenAPI: `openapi-ts` is MIT, generates typed clients (Fetch, Axios, Angular, Next.js, Nuxt) and TanStack Query plugins [S43]. Component library options were not researched (unconfirmed).

Recommendation, Python or TypeScript: Next.js with the audio element in the root layout (or SPA behind a prerendered public layer), clients generated with openapi-ts from the FastAPI/NestJS OpenAPI document. Would change if: no SEO need for public track pages (plain Vite SPA), or team prefers Svelte.

## Reference architecture

```mermaid
flowchart LR
  Web[Web: Next.js] --> API
  Mobile[Mobile app] --> API
  API[API: FastAPI or NestJS] --> PG[(PostgreSQL + pgvector + pg_trgm)]
  API -- presigned multipart URLs --> Client
  Client -- direct upload --> R2[(Object storage: R2)]
  API -- enqueue --> Q[(Queue: Valkey/RabbitMQ)]
  Q --> W[Python workers: ffprobe, ffmpeg, BPM, genre, embedding, peaks]
  W --> R2
  W --> PG
  CDN[CDN + signed URLs] --> R2
  Web --> CDN
  Mobile --> CDN
  API --> S[Search: Postgres FTS, later Meilisearch]
  Rec[Batch recommender: implicit ALS + pgvector] --> PG
```

Flow: client asks API for upload; API returns presigned parts; client uploads to the bucket; API marks track "processing" and enqueues; worker validates, transcodes, normalises loudness, computes BPM/genre/embedding and peaks, writes derived files to storage and metadata to Postgres; API serves signed CDN URLs; listen events go to Postgres; nightly job refreshes recommendations.

Budget mapping (design estimate, not a sourced price): $0, free tiers of R2 [S2], Supabase [S16]/Firebase [S18] auth, workers on a local machine; about $25/month, one small VM plus R2; about $100/month, separate worker host, managed Postgres, CDN. VM and Postgres host prices were not researched.

## Risks and open questions

- MinIO and LocalStack open repos are archived [S1][S11]; any older guide that uses them needs changing.
- AGPL/GPL components (Essentia, ParadeDB, Zitadel, MinIO, Redis 8 option, Typesense GPL, audiowaveform GPL) require a licensing review; Meilisearch Enterprise is BUSL [S12][S14][S33][S1][S7][S13][S31].
- MTG model weights are non-commercial by default [S34]; decision on a commercial licence or alternative embeddings model is open.
- Music licensing and copyright (uploaded tracks, takedown, royalties) is outside this research.
- Not researched or unconfirmed: Spring Boot, ASP.NET Core, Go, Fastify, DASH, ffmpeg loudnorm parameters, OpenSearch, Dramatiq/RQ, Keycloak/Zitadel pricing, Authentik/Ory, Flyway, Nuxt/Angular, React Native/mobile stack, hosting VM prices.
- Latest versions are not shown for many repos (fetch returned no Releases section); check package registries before pinning.
- AWS S3 Standard per-GB storage price could not be extracted from the pricing page.
- Several pricing pages are undated; read as of 2026-11-22 fetch.

## Sources

(URL · what it supported · date seen; all seen 2026-11-22)

- [S1] https://github.com/minio/minio · MinIO AGPLv3, archived 2026-04-25, source-only, AIStor alternatives · 2026-11-22
- [S2] https://developers.cloudflare.com/r2/pricing/ · R2 storage/operation prices, free tier, free egress · 2026-11-22
- [S3] https://www.backblaze.com/cloud-storage/pricing · B2 price, egress policy · 2026-11-22
- [S4] https://www.postgresql.org/support/versioning/ · Postgres supported versions, 19 released 2026-11-19 · 2026-11-22
- [S5] https://github.com/pgvector/pgvector · pgvector 0.8.7, index types, dimension limits · 2026-11-22
- [S7] https://redis.io/blog/agplv3/ · Redis 8 AGPLv3, SSPL history (published 2025-05-01, updated 2026-11-13) · 2026-11-22
- [S8] https://github.com/valkey-io/valkey · Valkey BSD-3-Clause, LF Projects · 2026-11-22
- [S9] https://aws.amazon.com/s3/pricing/ · S3 free credits, 100 GB egress free, partial prices · 2026-11-22
- [S10] https://garagehq.deuxfleurs.fr/ · Garage S3 compatibility and use cases · 2026-11-22
- [S10b] https://github.com/seaweedfs/seaweedfs · SeaweedFS Apache-2.0, S3 features · 2026-11-22
- [S11] https://github.com/localstack/localstack · LocalStack archived 2026-03-23, Apache-2.0, Hobby plan · 2026-11-22
- [S12] https://github.com/meilisearch/meilisearch · Meilisearch MIT/BUSL, hybrid, facets · 2026-11-22
- [S13] https://github.com/typesense/typesense · Typesense GPL-3.0, memory figures, vector search · 2026-11-22
- [S14] https://github.com/paradedb/paradedb · ParadeDB AGPL-3.0, features · 2026-11-22
- [S15] https://clerk.com/pricing · Clerk MRU tiers and Pro price · 2026-11-22
- [S16] https://supabase.com/pricing · Supabase plans and Auth MAU · 2026-11-22
- [S17] https://auth0.com/pricing · Auth0 free 25k MAU, 10k MAU quotes · 2026-11-22
- [S18] https://firebase.google.com/pricing · Firebase Auth free MAU · 2026-11-22
- [S19] https://github.com/keycloak/keycloak · Keycloak Apache-2.0 · 2026-11-22
- [S19b] https://github.com/zitadel/zitadel · Zitadel AGPL-3.0 and cloud · 2026-11-22
- [S20] https://github.com/celery/celery · Celery 5.7.0, BSD, brokers, Python versions · 2026-11-22
- [S21] https://github.com/taskiq-python/taskiq · Taskiq MIT, async, brokers · 2026-11-22
- [S22] https://github.com/python-arq/arq · arq maintenance-only · 2026-11-22
- [S23] https://github.com/taskforcesh/bullmq · BullMQ MIT, Redis/Postgres, multi-language · 2026-11-22
- [S24] https://github.com/fastapi/fastapi · FastAPI MIT, OpenAPI · 2026-11-22
- [S25] https://github.com/nestjs/nest · NestJS MIT, packages · 2026-11-22
- [S26] https://github.com/honojs/hono · Hono MIT, runtimes · 2026-11-22
- [S27] https://tus.io/protocols/resumable-upload · tus 1.0.0 protocol · 2026-11-22
- [S28] https://docs.aws.amazon.com/AmazonS3/latest/userguide/mpuoverview.html · multipart process, abort lifecycle, billing of parts · 2026-11-22
- [S29] https://docs.aws.amazon.com/AmazonS3/latest/userguide/qfacts.html · multipart limits · 2026-11-22
- [S30] https://developers.cloudflare.com/r2/api/s3/presigned-urls/ · R2 presigned URL limits · 2026-11-22
- [S31] https://github.com/bbc/audiowaveform · peaks tool, GPL-3.0 · 2026-11-22
- [S32] https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-signed-urls.html · CloudFront signed URLs and Range GET expiry · 2026-11-22
- [S33] https://github.com/MTG/essentia · Essentia AGPL-3.0 · 2026-11-22
- [S34] https://essentia.upf.edu/models.html · MTG models CC BY-NC-SA 4.0 · 2026-11-22
- [S35] https://ffmpeg.org/ffmpeg-filters.html#loudnorm · fetch truncated before loudnorm text (unconfirmed use) · 2026-11-22
- [S36] https://developer.apple.com/documentation/http-live-streaming/hls-authoring-specification-for-apple-devices · HLS codecs, segment length, ladder, loudness · 2026-11-22
- [S37] https://github.com/sqlalchemy/alembic · Alembic MIT · 2026-11-22
- [S38] https://github.com/drizzle-team/drizzle-orm · Drizzle Apache-2.0, drizzle-kit · 2026-11-22
- [S39] https://github.com/prisma/prisma · Prisma Apache-2.0, v8 RC, pgvector extension · 2026-11-22
- [S40] https://github.com/benfred/implicit · implicit MIT, ALS/BPR · 2026-11-22
- [S41] https://nextjs.org/docs/app/getting-started/layouts-and-pages · layouts preserve state (updated 2026-08-25) · 2026-11-22
- [S42] https://github.com/sveltejs/kit · SvelteKit MIT · 2026-11-22
- [S43] https://github.com/hey-api/openapi-ts · openapi-ts MIT, clients · 2026-11-22
