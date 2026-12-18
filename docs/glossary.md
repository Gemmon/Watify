# Glossary

Terms used across the Watify documentation, the [plan](../plan.md), the [decisions log](decisions-log.md) and the [issues](plan/issues.md), in alphabetical order. The "See" column points at the decision, plan section or document that uses the term most.

| Term | Meaning | See |
|---|---|---|
| AAC-LC | The Advanced Audio Coding low-complexity profile. Watify stores one AAC-LC 160 kbps, 48 kHz stereo `.m4a` per track because it plays natively in every browser and in ExoPlayer. | D-018 |
| Access token | A short-lived JWT (HS256 with a key id, 15 minutes) sent as `Authorization: Bearer`. The web keeps it in memory only. | D-022 |
| AcoustID | A web service that identifies known released recordings from a Chromaprint fingerprint; free for non-commercial use, at most 3 requests per second. Not used by Watify (D-062 dropped the lookup). | D-019, D-062 |
| `ACTIVE_ANALYZER_VERSION` | The environment variable that selects which analyzer version's rows search, browse and recommendations read; switching it after a backfill moves reads to a new model. | plan.md § 5, #13 |
| ADR | Architecture decision record: one file per decision in `docs/adr/`, with a matching row in the decisions log. | [AGENTS.md](../AGENTS.md) |
| age | A small file-encryption tool. Nightly database dumps are encrypted with `age` to a public key (`BACKUP_AGE_RECIPIENT`); the private key stays offline with the owner. | D-028, #51 |
| Alembic | The SQLAlchemy migration tool; the only way the schema changes. Runs as Fly's release command on deploy. | D-013, D-014 |
| Analyzer | The pluggable interface (`name`, `model_id`, `model_version`, `analyze(path)`) behind which all audio ML runs, so the Essentia models can be swapped for permissive ones. | D-005, [audio pipeline](architecture/audio-pipeline.md) |
| Audio focus | Android's mechanism for deciding which app plays sound; the playback service pauses or ducks when another app takes focus. | plan.md § 12 |
| Becoming noisy | The Android event fired when headphones disconnect; Watify pauses playback on it. | plan.md § 12, #36 |
| Bit-error rate (BER) | The share of differing bits between two Chromaprint fingerprints at their best alignment; below a threshold two uploads count as the same recording. Not used by Watify since D-062. | D-019, D-062 |
| Block | A user action that hides the other user's content in both directions in feed, search, comments, playlists and recommendations. | D-029, #26 |
| BPM | Beats per minute, the tempo of a track. Watify estimates it with two Essentia methods and stores a confidence and an octave flag. | D-005, plan.md § 5 |
| BPM bucket | A tempo range used for browsing: under 80, 80-99, 100-119, 120-139, 140-159, 160+. | plan.md § 8 |
| Chromaprint (fpcalc) | An open-source audio fingerprinting library; its `fpcalc` command produces an audio fingerprint. Not used by Watify since D-062 dropped duplicate detection. | D-019, D-062 |
| ci-gate | The one CI job that always runs and is green only when every job the pull request triggered passed; it stands in for required checks that path filters would leave pending. | D-027, #45 |
| Class A and Class B operations | Cloudflare R2's billing units for write-like and read-like requests (1M and 10M free a month); Range reads count as Class B. | D-018 |
| Client event id | A unique id the client attaches to each listen event so that a resent batch is not counted twice. | plan.md § 7, #18 |
| Closed beta | The first release to a small group of invited users, opened only after the launch checklist in #53. | plan.md § 15 |
| Cold start (hosting) | The delay when a stopped service starts on the first request: the Fly API machine, the on-demand worker or a suspended Neon database. | D-006, #3 |
| Cold start (recommendations) | Having no history for a new user or a new track; Watify answers with onboarding genres and audio embeddings. | D-021 |
| Credential Manager | The Android API that shows the Google account picker and returns a Google ID token for sign-in. | D-025, #15 |
| Discogs-EffNet | An Essentia model that turns audio into an embedding (trained on Discogs style labels); its weights are CC BY-NC-SA 4.0. | D-005 |
| Discogs taxonomy | Discogs' two-level genre list: 400 styles under 15 top-level genres, labelled `Genre---Style`. | D-005, [audio pipeline](architecture/audio-pipeline.md) |
| Done when | The checkable condition in every issue; an issue closes only when it holds. | [AGENTS.md](../AGENTS.md) |
| Effective genre and BPM | The uploader's override if one exists, otherwise the active analysis; every filter and display uses it. | plan.md § 8 |
| Embedding | A fixed-length vector that describes how a track sounds; nearby vectors sound alike. Stored as `halfvec` in pgvector. | D-014, D-021 |
| Expand/contract migration | A schema change split in two releases: first add the new shape while the old one still works, then remove the old shape one release later, so a deploy or rollback never breaks the running release. | [AGENTS.md](../AGENTS.md) |
| Faststart | An MP4/M4A layout (`-movflags +faststart`) that puts the index at the start of the file so playback can begin before the whole file downloads. | D-018 |
| Flycast | Fly.io's private address for an app inside the organisation's network; the worker is reachable only there, and a request to it can start a stopped machine (autostart through Flycast is unconfirmed until the spike). | D-015, #3 |
| Foreground service | An Android service with a visible notification that the system keeps alive; playback uses type `mediaPlayback`, uploads use type `dataSync`. | D-025, #36, #37 |
| Genre Discogs400 | The Essentia classifier head that scores 400 Discogs styles from Discogs-EffNet embeddings; Watify keeps the top 3. | D-005 |
| halfvec | pgvector's half-precision vector type; it halves storage compared with `vector`, which matters inside Neon Free's 1 GB. | D-014 |
| held_for_review | A track state that waits for a moderator; nothing in it is published until a moderator decides. Since D-062 processing never puts a track there by itself. | D-019, D-062 |
| Hit-rate@10 | The share of held-out listens whose track appears in the top 10 recommendations; compared with a popularity baseline. | plan.md § 9, #25 |
| HNSW | Hierarchical Navigable Small World, the approximate nearest-neighbour index pgvector uses for fast similarity search. | D-014, #24 |
| Idempotency | An operation that gives the same result when repeated: upload `complete`, listen events (by `client_event_id`), account deletion and every worker task are idempotent. | D-015, #9, #18 |
| Impression | A record that a recommended track was shown on a shelf at a position (`rec_impressions`); clicks are matched through the listen source. | D-021, #25 |
| Keyset pagination | Paging with an opaque cursor built from the last row's sort key instead of an offset, so pages stay fast and stable as rows are added. | plan.md § 2 |
| Listen event | A client report of a play's `start` or `end` with position and source; the `end` carries listened ms and is sent on completion, skip, stop or app close; a play counts at 30 s or more. Raw events are kept 180 days, then rolled up into `listen_daily`. | plan.md § 7 |
| Loudness normalisation | Adjusting each track to the same perceived loudness (-14 LUFS integrated) with ffmpeg: `ebur128` measures, one gain and a limiter apply (D-081, D-072), so tracks play at similar volume. | D-018, #10 |
| LUFS | Loudness Units relative to Full Scale, the EBU R128 measure of perceived loudness. | D-018 |
| Console mailer | The mail sender for local runs and tests (`MAIL_BACKEND=console`): it logs each email with its links instead of sending it. | plan.md § 1, D-031 |
| Media3 | The AndroidX media library (ExoPlayer, MediaSession); Watify's Android player and service are built on it. | D-004, D-025 |
| Media Session API | The browser API that shows track metadata and handles OS media keys for the web player. | D-024 |
| MediaSessionService | The Media3 service class that keeps playback running in the background with notification and lock-screen controls. | D-025, #36 |
| MMR | Maximal marginal relevance: re-ranking that trades a little similarity for variety so a list is not ten near-copies. | D-021, #24 |
| Model version | The version string stored with every analysis row and embedding; new versions are backfilled beside old ones. | D-005, #13 |
| oasdiff | A tool that compares two OpenAPI documents and fails on breaking changes such as a removed response field. | #41 |
| Octave flag | Set when a BPM estimate may be half or double the true tempo; the track then shows both values and the uploader can press ×2 or ÷2. | plan.md § 5, § 8 |
| OpenAPI drift check | The CI check that fails when `backend/openapi.json` no longer matches the code. | plan.md § 2, #45 |
| Pages Function proxy | A Cloudflare Pages Function at `/api/*` that forwards to the Fly API so the browser sees one origin and the refresh cookie is first-party. | D-023 |
| Peaks | About 1,000 amplitude values per track in JSON, computed with numpy, used to draw the waveform. | D-018 |
| pg_trgm | The Postgres trigram extension; it matches strings with typos (`tehcno` finds `techno`). | D-020 |
| pgvector | The Postgres extension for vectors and nearest-neighbour search (HNSW). | D-014 |
| PKCE | Proof Key for Code Exchange: an OAuth extension that binds the authorization code to the client that asked for it. Used in the web Google flow. | D-010, #15 |
| Play internal testing | The Google Play testing track that delivers builds to a list of the team's testers; Watify's planned MVP distribution channel until D-096 dropped Play; historical. | D-025, D-096 |
| Presigned URL | A time-limited URL signed with storage credentials that lets a client PUT or GET one object directly: uploads expire after 15 minutes, streams after 1 hour. | D-016, D-017, D-018 |
| problem+json | `application/problem+json` (RFC 9457), the error body format of every API error. | plan.md § 2 |
| Procrastinate | A Python task queue that stores jobs in Postgres; Watify's job queue since the spike confirmed it (`watify.queue`, tables `procrastinate_*`). | D-015, D-035 |
| Range request | An HTTP request for part of a file (`Range: bytes=...`), answered with 206; players use it to seek. | D-018 |
| Refresh token family | All refresh tokens descended from one login by rotation; replaying a used token revokes the whole family. | D-022 |
| Release command | A Fly.io command run once before a new release takes traffic; Watify runs `alembic upgrade head` there. | D-027 |
| RPO and RTO | Recovery point objective (how much data may be lost) and recovery time objective (how long a restore may take); derived as 24 hours and 4 hours. | [non-functional](requirements/non-functional.md) |
| Scale to zero | Stopping compute when idle and starting it on the next request: the Fly API (`min_machines_running = 0`), the worker and Neon all do it. | D-006 |
| Schemathesis | A tool that generates requests from the OpenAPI document and checks the API never answers 5xx. | D-026, #41 |
| SeaweedFS | An Apache-2.0 S3-compatible object store used locally and in tests in place of R2. | D-016 |
| SimpleCache | The Media3 disk cache used for streamed audio on Android, bounded with least-recently-used eviction. | D-025 |
| SKIP LOCKED | `SELECT ... FOR UPDATE SKIP LOCKED`: lets several workers take different jobs from one Postgres table without blocking each other. | D-015 |
| Spike | Issue #3: a short investigation that confirms or refutes the "unconfirmed" research facts before code depends on them. | plan.md § 1, #3 |
| Strike | A recorded, upheld copyright violation against a user; the third upheld copyright strike bans uploads. | D-029, #26 |
| Taste vector | A per-user embedding: the recency-weighted mean of liked (weight 3), completed (1) and skipped (-0.5) tracks' embeddings, refreshed by a job. | D-021 |
| Track status | One of `draft`, `uploaded`, `processing`, `ready`, `published`, `rejected`, `failed`, `held_for_review`, `removed`, changed only by the state machine. | plan.md § 4, #9 |
| tsvector | Postgres' full-text search document type; tracks get one over title, artist, tags and genre labels with the `simple` config and unaccent. | D-020 |
| UGC | User-generated content. Because users upload and comment, Google Play requires (and Watify keeps as its own rule) terms before posting, reporting, blocking and moderation. | D-009, D-029 |
| unaccent and citext | Postgres extensions: `unaccent` strips accents for search, `citext` makes email comparison case-insensitive. | D-014 |
| Upload quota | The per-user daily limit on new tracks (configurable, default 20). | plan.md § 4, #9 |
| Visibility helper | The one API function every read path uses so that blocks, removals, privacy and publication rules apply everywhere. | #26 |
| Worker wake | The API's `POST {WORKER_WAKE_URL}/wake` after enqueueing a job, retried with backoff on 503 or a connection error; the worker drains the queue and, when idle for `WORKER_EXIT_WHEN_IDLE_SECONDS`, stops accepting wakes, re-checks the queue and exits only if it is empty. | D-015, #5 |
| WorkManager | The Android library for deferrable background work; Watify uses it for uploads (foreground, `dataSync`) and listen events (ordinary work). | D-025 |
