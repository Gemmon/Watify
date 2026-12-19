# Data model

The schema as the Alembic migrations in `backend/src/watify/migrations/versions/` create it: the baseline `0001_baseline.py` (#6), accounts and terms `0002_accounts_terms.py` (#14), the job queue `0003_procrastinate_queue.py` (#5), and the listen reason `0005_listen_reason.py` (#18). Every table below exists in the database with exactly these columns, types and nullability; `backend/tests/integration/test_migrations.py` compares this file with the migrated database in CI, so a migration that changes the schema updates this file in the same pull request.

One PostgreSQL 18 database with the extensions `vector`, `pg_trgm`, `unaccent` and `citext` holds accounts, tracks, analysis, embeddings, search indexes, social data, behaviour logs, moderation and the job queue (D-014, D-015, D-020). Schema changes go only through Alembic, expand then contract ([AGENTS.md](../../AGENTS.md)); schema conventions are D-033.

## Conventions

| Topic | Rule | Source |
|---|---|---|
| Primary keys | `uuid` with default `uuidv7()` (built into PostgreSQL 18) for every id the API exposes; `bigint` identity for append-only logs; composite keys for pure link tables | D-033 |
| Timestamps | `timestamptz`, `now()` default where the row's creation sets it; `updated_at` is set by the write path | D-033 |
| Status columns | `text` with a check constraint listing the allowed values, never a Postgres enum: adding a value is one constraint swap, which keeps expand/contract simple | D-033 |
| Names | PostgreSQL's default names: `<table>_pkey`, `<table>_<column>_fkey`, `<table>_<columns>_key`, `<table>_<columns>_idx`; checks `<table>_<name>_check` (`watify.db.NAMING_CONVENTION`) | D-033 |
| Foreign keys | Explicit `ON DELETE` on every key, chosen so deleting a `users` row (#16) leaves no row naming that user: owned rows cascade, evidence and listen data keep the row with the key set to null | #6, #16 |
| Embeddings | `halfvec(1280)` (Discogs-EffNet), HNSW index with cosine distance, one table per embedding model | D-014, D-033 |
| Search | `tracks.search_document` maintained by `refresh_search_document(track_ids, active_model_version)`; see [Search](#search) | D-020 |

Type cells use PostgreSQL's own type names (`timestamptz` = `timestamp with time zone`). "Null" says whether the column accepts null.

## Entity-relationship diagram

```mermaid
erDiagram
  users ||--o{ auth_identities : "signs in with"
  users ||--o{ refresh_tokens : holds
  users ||--o{ email_tokens : receives
  users ||--o{ terms_acceptances : accepts
  terms_versions ||--o{ terms_acceptances : "accepted as"
  users ||--o{ tracks : owns
  tracks ||--o{ track_files : stores
  tracks ||--o{ track_analysis : "analysed as"
  tracks ||--o{ track_analysis_failures : "failed analysis"
  tracks ||--o{ track_embeddings_discogs_effnet : "embedded as"
  tracks ||--o| track_overrides : "corrected by"
  tracks ||--o| track_stats : "counted in"
  users ||--o{ likes : gives
  tracks ||--o{ likes : receives
  users ||--o{ playlists : owns
  playlists ||--o{ playlist_tracks : contains
  tracks ||--o{ playlist_tracks : "listed in"
  users ||--o{ follows : "follows (follower)"
  users ||--o{ follows : "is followed (followee)"
  tracks ||--o{ comments : has
  users ||--o{ comments : writes
  comments ||--o{ comments : "replied to by"
  users ||--o{ blocks : "blocks (blocker)"
  users ||--o{ blocks : "is blocked"
  users |o--o{ listen_events : "listened, null once anonymised"
  tracks ||--o{ listen_events : "played in"
  users |o--o{ listen_daily : "rolled up, null once anonymised"
  tracks ||--o{ listen_daily : "rolled up"
  users ||--o{ user_taste : has
  users ||--o{ rec_impressions : sees
  tracks ||--o{ rec_impressions : "shown in"
  users ||--o{ onboarding_genres : picks
  users |o--o{ reports : files
  reports |o--o{ moderation_actions : "resolved by"
  users |o--o{ moderation_actions : takes
  moderation_actions |o--o{ strikes : "upheld as"
  users ||--o{ strikes : receives
  users |o--o{ audit_log : "acts in"
  banned_identities {
    text email_sha256
    text reason
    integer strike_count
    timestamptz expires_at
  }
  procrastinate_workers |o--o{ procrastinate_jobs : runs
  procrastinate_jobs ||--o{ procrastinate_events : "logged in"
  procrastinate_jobs |o--o{ procrastinate_periodic_defers : "deferred as"
```

`banned_identities` has no foreign keys, and the queue tables (Procrastinate's, see [Queue](#queue)) none to the rest of the schema.

## Accounts

### users

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key, default `uuidv7()` |
| email | citext | no | Unique; case-insensitive |
| email_verified_at | timestamptz | yes | Set by `/auth/verify` |
| password_hash | text | yes | argon2id (D-022); null for Google-only accounts |
| display_name | text | no | Shown as artist name; trigram-indexed; part of the search document |
| locale | text | yes | Account language. Allowed values are `en`, `pl`, `fr`, `de` and `es` (0020, D-091). |
| bio | text | yes | Profile field (plan.md § 6) |
| avatar_key | text | yes | Storage key of the avatar |
| role | text | no | `user` (default) or `admin`; admin gates `/admin/*` (#26) and is set by the admin role endpoint or `python -m watify.admin promote <email>`, both audit-logged (D-083) |
| status | text | no | `active` (default), `banned` or `deleted`; `deleted` blocks login while `delete_account` runs (#16) |
| banned_until | timestamptz | yes | Deadline for a temporary suspension. Null with `status = banned` means permanent (0015, D-083). |
| upload_banned | boolean | no | Default false; set by the third upheld copyright strike (#26) |
| profile_cleared_at | timestamptz | yes | Set when an admin clears the bio and avatar (#26) |
| created_at | timestamptz | no | Default `now()` |
| updated_at | timestamptz | no | Default `now()` |

- Keys and indexes: unique `email`; GIN trigram `users_display_name_trgm_idx` on `display_name` (D-020) and `users_display_name_unaccent_trgm_idx` on `immutable_unaccent(display_name)` (0006, D-049).
- Directory pages use indexes on (`created_at`, `id`) with variants prefixed by `status` or `role`. A partial index on `banned_until` covers the daily expiry sweep.
- After a display-name change, the reindex task refreshes the user's tracks (`watify.search_index.reindex_owner_tracks`).
- On delete: the `delete_account` job (#16) removes storage objects first and deletes this row last; the keys below cascade or set null.

### auth_identities

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key |
| user_id | uuid | no | FK `users`, ON DELETE CASCADE |
| provider | text | no | `google` (check constraint; Apple joins with iOS) |
| subject | text | no | Google `sub` claim |
| created_at | timestamptz | no | |

- Keys and indexes: unique (`provider`, `subject`); index `user_id`.

### refresh_tokens

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key |
| user_id | uuid | no | FK `users`, ON DELETE CASCADE |
| token_hash | bytea | no | Hash of a random 256-bit value; the raw value is never stored (D-022) |
| family_id | uuid | no | All rotations of one login share it; reuse revokes the family |
| expires_at | timestamptz | no | 30 days after issue |
| used_at | timestamptz | yes | Set when rotated |
| revoked_at | timestamptz | yes | Logout, family revocation, account deletion |
| created_at | timestamptz | no | |

- Keys and indexes: unique `token_hash`; index `family_id`; index `user_id`.

### email_tokens

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key |
| user_id | uuid | no | FK `users`, ON DELETE CASCADE |
| purpose | text | no | `verify`, `reset` or `email_change` |
| token_hash | bytea | no | Single-use, stored hashed (#14) |
| new_email | citext | yes | Set exactly when `purpose = 'email_change'` (check constraint, #16) |
| expires_at | timestamptz | no | 24 hours for verification (plan.md § 6), 1 hour for a password reset (#14) |
| used_at | timestamptz | yes | |
| created_at | timestamptz | no | |

- Keys and indexes: unique `token_hash`; index `user_id`.

### terms_acceptances

| Column | Type | Null | Notes |
|---|---|---|---|
| user_id | uuid | no | FK `users`, ON DELETE CASCADE |
| terms_version | text | no | FK `terms_versions`, ON DELETE RESTRICT (an accepted version is never deleted) |
| accepted_at | timestamptz | no | |

- Keys and indexes: primary key (`user_id`, `terms_version`); index `terms_version`.
- Written at registration for the version the user accepted (#14); `POST /me/terms` records re-acceptance of a newer version (#27).

### terms_versions

Every published version of the terms of use (D-029). The current version is the one with the newest `published_at` that is not in the future; `require_current_terms` (`watify.accounts.deps`) refuses posting with a 403 `terms-not-accepted` problem until the user has accepted it.

| Column | Type | Null | Notes |
|---|---|---|---|
| version | text | no | Primary key; seeded with `2026-12-03-placeholder` by migration 0002; migration 0004 adds `2026-12-04-draft`, the drafted texts of #27 (D-038); migration 0022 adds `2026-12-19`, the owner-approved texts of #28 (D-102) |
| published_at | timestamptz | no | Default `now()`; a future value schedules the version |
| created_at | timestamptz | no | Default `now()` |

- Keys and indexes: index `published_at`.

## Tracks

### tracks

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key; also the storage prefix `tracks/{track_id}/` |
| owner_id | uuid | no | Uploader; FK `users`, ON DELETE CASCADE (the deletion job also deletes the storage prefix) |
| title | text | no | Trigram-indexed |
| description | text | yes | |
| tags | text[] | no | Default empty |
| status | text | no | `draft` (default), `uploaded`, `processing`, `ready`, `published`, `rejected`, `failed`, `held_for_review`, `removed`; legal moves in `watify.domain.tracks.ALLOWED`, written only by `watify.tracks.service.change_status` (D-037) |
| status_reason | text | yes | Rejection, failure or hold reason: `too_large`, `not_audio` (#9), `too_long` (#10), `processing_error`, a hold reason (#12); shown to the owner only |
| visibility | text | no | `public` (default) or `private`; others see a track only when it is `published` and `public` (`watify.visibility`, D-037) |
| publish_when_ready | boolean | no | Default `false`; the worker publishes the track in the transaction that makes it ready, if its owner may still upload (0010, D-082); shown to the owner only |
| duration_ms | integer | yes | From ffprobe; not negative |
| published_at | timestamptz | yes | Feed and "new" sort key |
| matched_track_id | uuid | yes | Duplicate evidence; unused since D-062 (no duplicate check), kept until a contract migration; FK `tracks`, ON DELETE SET NULL |
| upload_expires_at | timestamptz | no | For a draft: when its upload links stop working. Default 15 minutes from now; set from `UPLOAD_URL_EXPIRES_SECONDS` (0011, D-074) |
| cover_expected | boolean | no | Default false. A cover upload link was handed out, so the server waits up to 2 minutes for the cover before it finishes the upload (0011, D-074) |
| details_pending | boolean | no | Default false. True for a draft made while its form was still open: neither the server nor `complete` finishes it until `PATCH /tracks/{id}` sets it to false (0012, D-075) |
| deleted_at | timestamptz | yes | Set when the owner deleted a track that had an open report: it is `removed`, hidden from everyone, its owner included, and erased by `tracks.purge_deleted` once no report is open or 90 days later (0017, D-088) |
| cover_pending_since | timestamptz | yes | Set while the worker resizes a cover the owner changed after upload; the track answers `cover_processing` (0017, D-088) |
| search_document | tsvector | no | Default empty; see [Search](#search) |
| created_at | timestamptz | no | |
| updated_at | timestamptz | no | |

- Keys and indexes: GIN `tracks_search_document_idx`; GIN trigram `tracks_title_trgm_idx` on `title` and `tracks_title_unaccent_trgm_idx` on `immutable_unaccent(title)` (0006, D-049); `tracks_status_published_at_id_idx` on (`status`, `published_at` desc, `id` desc) for keyset feeds and browse; index `owner_id`; index `matched_track_id`.
- Moderation removal is the `removed` status, not a delete, so it can be restored (`POST /admin/moderation/{id}/actions`, D-043).
- The daily upload quota counts a user's rows by `created_at` over a rolling 24 hours, whatever their status (D-037), plus the drafts discarded in that time beyond the first 5 (D-075).

### discarded_uploads

A draft its owner discarded (`DELETE /tracks/{id}`, D-075), remembered for a day (0012).

| Column | Type | Null | Notes |
|---|---|---|---|
| track_id | uuid | no | Primary key: the id of the deleted draft, and its storage prefix |
| owner_id | uuid | yes | FK `users`, ON DELETE SET NULL, so the objects are still cleaned up after an account deletion |
| created_at | timestamptz | no | When the draft was created; counted by the daily quota beyond 5 a day |
| delete_after | timestamptz | no | 24 hours after `created_at`, or 30 minutes after the last link expired if later: the periodic `tracks.delete_stale_drafts` then deletes the prefix again (a PUT may have been running) and this row |

- Keys and indexes: index `owner_id`.

### multipart_uploads

One row per multipart draft (0013, D-076). Received parts come from object storage. The row is removed when the upload ends.

| Column | Type | Null | Notes |
|---|---|---|---|
| track_id | uuid | no | Primary key, references `tracks` with cascade deletion |
| size_bytes | bigint | no | Expected length of the original in bytes |
| part_size | integer | no | Length of each part except the last |
| content_type | text | no | Media type applied to the assembled original |
| upload_id | text | yes | Storage upload ID, set on the first signing request |
| completed_at | timestamptz | yes | When the parts were assembled, used for the cover grace period |

### track_files

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key |
| track_id | uuid | no | FK `tracks`, ON DELETE CASCADE |
| kind | text | no | `original`, `stream`, `cover` or `peaks` |
| variant | text | yes | Cover size `512` or `256`; null for the other kinds |
| storage_key | text | yes | `tracks/{track_id}/original`, `stream.m4a`, `peaks.json`, `cover-{size}.webp` (plan.md § 4). Cleared when the object is deleted. The `original` row is created with the draft (#9). The worker turns the uploaded `cover-original` into two `cover` rows and deletes the upload (#10). |
| size_bytes | bigint | yes | Set after the HEAD check at `complete` (D-017); not negative |
| bit_rate | integer | yes | AAC encoder target in bits per second on new `stream` rows (128000 or 160000, D-090, migration 0019). Older rows and other file kinds have null. |
| sha256 | text | yes | Lower-case hex SHA-256 of the file; no longer a duplicate key since D-062, and null on new `original` rows since D-081 |
| fingerprint | integer[] | yes | Chromaprint raw fingerprint (`fpcalc -raw`, 32-bit values stored as signed integers); only on the `original` row (check constraint), kept across re-analysis; never written since D-062 (no duplicate check) |
| object_deleted_at | timestamptz | yes | Set when the object is removed; the row stays with `sha256` |
| delete_after | timestamptz | yes | Starts when analysis ends. Success sets one hour. Terminal failure sets seven days if unset. A later success takes the earlier of the existing deadline and one hour from success. The worker sweeps expired originals each time it starts, in the background once it serves wakes. `tracks.delete_expired_originals` is the daily backstop (D-090). |
| created_at | timestamptz | no | |
| loudness_lufs | real | yes | Only on the `original` row: integrated loudness of the whole original (pass 1, LUFS), stored when the track becomes ready; the analysis job records it in `track_analysis.loudness_lufs` (D-045, D-051, 0007) |

- Keys and indexes: unique `storage_key` (several nulls allowed); unique (`track_id`, `kind`, `variant`) with NULLS NOT DISTINCT, so one row per kind and cover size; `track_files_sha256_idx` on `sha256` where `kind = 'original'`.

## Analysis

### track_analysis

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key |
| track_id | uuid | no | FK `tracks`, ON DELETE CASCADE |
| analyzer | text | no | For example `essentia` |
| model_id | text | no | |
| model_version | text | no | Matched against `ACTIVE_ANALYZER_VERSION` |
| bpm | real | yes | Positive |
| bpm_confidence | real | yes | |
| octave_flag | boolean | no | Default false; half or double time suspected |
| key | text | yes | |
| scale | text | yes | `major` or `minor` |
| loudness_lufs | real | yes | Integrated loudness |
| genres | jsonb | no | Default `[]`; top-3 Discogs styles with scores |
| top_genre | text | yes | One of the 15 top-level genres |
| top_style | text | yes | |
| acoustid_match | jsonb | yes | Unused: D-062 dropped the AcoustID lookup; to be dropped by a contract migration |
| analysis_ms | integer | yes | Timing per track (#11) |
| created_at | timestamptz | no | |

- Keys and indexes: unique (`track_id`, `analyzer`, `model_version`); index (`model_version`, `top_genre`); index (`model_version`, `bpm`).
- Rows of older versions stay until a later contract migration drops them (D-005, #13).
- Written by the job `tracks.analyze_track`, queued in the transaction that makes the track `ready` (D-051); the track's status does not wait for it.

### track_analysis_failures

| Column | Type | Null | Notes |
|---|---|---|---|
| track_id | uuid | no | FK `tracks`, ON DELETE CASCADE |
| model_version | text | no | The analyzer version whose job failed |
| attempts | integer | no | Runs made, last one included; positive |
| error | text | yes | Exception class and message, at most 500 characters; `original_deleted` when the original was gone |
| failed_at | timestamptz | no | Default `now()` |

- Keys and indexes: primary key (`track_id`, `model_version`).
- One row per track and version whose `tracks.analyze_track` job ran out of retries (D-051, 0007); the track API answers `analysis_status = failed` from it. A later successful run of the same version deletes it.

### track_embeddings_discogs_effnet

| Column | Type | Null | Notes |
|---|---|---|---|
| track_id | uuid | no | Part of the primary key; FK `tracks`, ON DELETE CASCADE |
| model_version | text | no | Part of the primary key (migration 0009, D-060): the vectors of two analyzer versions coexist during a backfill |
| embedding | halfvec(1280) | no | Discogs-EffNet (`discogs-effnet-bs64`) embedding, mean over patches (plan.md § 5) |
| created_at | timestamptz | no | |

- Keys and indexes: HNSW `track_embeddings_discogs_effnet_embedding_idx` on `embedding` with `halfvec_cosine_ops` (#24).
- A new model or dimension gets a new `track_embeddings_<model>` table and its own HNSW index, filled beside this one by the backfill (D-014, D-060); the steps are in [embedding-dimensions](../operations/embedding-dimensions.md).

### track_overrides

| Column | Type | Null | Notes |
|---|---|---|---|
| track_id | uuid | no | Primary key; FK `tracks`, ON DELETE CASCADE |
| genre | text | yes | |
| style | text | yes | |
| bpm | real | yes | Positive; includes the result of the ×2 and ÷2 actions |
| style_cleared | boolean | no | Default false; true when the uploader says the track has no style (`no_style` in the API, #166); `style` is then null |
| created_at | timestamptz | no | |
| updated_at | timestamptz | no | |

- Effective genre, style and BPM = this row's value where it is set, else the active analysis (plan.md § 8). The effective style is null when `style_cleared` is true, whatever the analysis found (#166, D-099). Kept as labelled data for a future classifier (plan.md § 5).

## Social

### likes

| Column | Type | Null | Notes |
|---|---|---|---|
| user_id | uuid | no | FK `users`, ON DELETE CASCADE |
| track_id | uuid | no | FK `tracks`, ON DELETE CASCADE |
| created_at | timestamptz | no | Recency weight for the taste vector |

- Keys and indexes: primary key (`user_id`, `track_id`); index `track_id`.

### playlists

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key |
| owner_id | uuid | no | FK `users`, ON DELETE CASCADE |
| title | text | no | |
| visibility | text | no | `public` (default) or `private`; reports apply to public playlists (#19) |
| removed_at | timestamptz | yes | Moderation removal; restorable (#26) |
| removed_by | uuid | yes | Admin who removed it; FK `users`, ON DELETE SET NULL |
| created_at | timestamptz | no | |
| updated_at | timestamptz | no | |

- Keys and indexes: index `owner_id`; index `removed_by`.
- Cover: derived from the first tracks' covers (plan.md § 7), not stored.
- A playlist with `removed_at` set is hidden from everyone but its owner by `playlist_visible` (`watify.visibility`, D-043).

### playlist_tracks

| Column | Type | Null | Notes |
|---|---|---|---|
| playlist_id | uuid | no | FK `playlists`, ON DELETE CASCADE |
| position | integer | no | Contiguous from 0; reorder runs in one transaction (#19) |
| track_id | uuid | no | FK `tracks`, ON DELETE CASCADE |
| added_at | timestamptz | no | |

- Keys and indexes: primary key (`playlist_id`, `position`), DEFERRABLE INITIALLY DEFERRED so a reorder can shift positions; index `track_id`.
- A cascaded track delete leaves a gap in positions; #19 renumbers on read or in the delete job.

### follows

| Column | Type | Null | Notes |
|---|---|---|---|
| follower_id | uuid | no | FK `users`, ON DELETE CASCADE |
| followee_id | uuid | no | FK `users`, ON DELETE CASCADE; check: not equal to `follower_id` |
| created_at | timestamptz | no | |

- Keys and indexes: primary key (`follower_id`, `followee_id`); index `followee_id`.

### comments

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key |
| track_id | uuid | no | FK `tracks`, ON DELETE CASCADE |
| author_id | uuid | no | FK `users`, ON DELETE CASCADE |
| parent_id | uuid | yes | FK `comments`, ON DELETE CASCADE; one level of replies only (enforced in the API) |
| body | text | no | Passed through the word filter (D-029) |
| removed_at | timestamptz | yes | Moderation removal (#26); restorable; hidden by `comment_visible` except from the author |
| created_at | timestamptz | no | |
| edited_at | timestamptz | yes | |
| deleted_at | timestamptz | yes | Deleted by its author or the track's owner (D-054); hidden from everyone by `comment_visible`, with its replies; the row stays for moderators |
| deleted_by | uuid | yes | FK `users`, ON DELETE SET NULL; who deleted it |

- Keys and indexes: index (`track_id`, `created_at`, `id`) for keyset lists; index `author_id`; index `parent_id`.
- Deleting a user's account deletes their comments and the replies under them (`ON DELETE CASCADE`). A comment deleted through the API is soft-deleted instead (`deleted_at`, D-054).

### blocks

| Column | Type | Null | Notes |
|---|---|---|---|
| blocker_id | uuid | no | FK `users`, ON DELETE CASCADE |
| blocked_id | uuid | no | FK `users`, ON DELETE CASCADE; check: not equal to `blocker_id` |
| created_at | timestamptz | no | |

- Keys and indexes: primary key (`blocker_id`, `blocked_id`); index `blocked_id` (blocks apply in both directions).

## Behaviour

### listen_events

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint | no | Primary key, identity |
| user_id | uuid | yes | FK `users`, ON DELETE SET NULL: a deleted account's events stay, anonymised (D-029, #16) |
| track_id | uuid | no | FK `tracks`, ON DELETE CASCADE |
| event | text | no | `start` or `end`; one of each per play, no periodic progress events |
| position_ms | integer | no | Not negative |
| listened_ms | integer | yes | Set on `end` (completion, skip, stop or app close); a play counts at 30,000 ms or more. A `start` with no `end` after 24 hours is closed by the nightly job |
| reason | text | yes | Set on `end`: `complete`, `skip`, `stop` or `close` (check constraint; migration 0005, D-042); the nightly job writes `close` with `listened_ms` 0 |
| source | text | no | `search`, `playlist`, `recs:<shelf>`, `feed`, `track` (#18) |
| client_event_id | uuid | no | Idempotency key from the client |
| occurred_at | timestamptz | no | Client time |
| received_at | timestamptz | no | Default `now()` |

- Keys and indexes: unique (`user_id`, `client_event_id`), NULLS DISTINCT so anonymised rows never collide; index (`user_id`, `occurred_at` desc); index `track_id`; index `occurred_at` for the retention job.
- Pairing (D-042): an `end` belongs to the latest earlier `start` of the same user and track; a `start` is open when the user has no `end` for that track at or after it. The nightly job closes starts received 24 hours ago or more with a derived `client_event_id`, so a rerun adds nothing.
- Retention: rows older than 180 days roll up into `listen_daily` and are then deleted by the nightly job, so the table stays small on Neon's free storage (D-006, #18).

### listen_daily

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint | no | Primary key, identity (`user_id` can be null, so it cannot be part of a primary key) |
| day | date | no | UTC day of `occurred_at` |
| user_id | uuid | yes | FK `users`, ON DELETE SET NULL (anonymised) |
| track_id | uuid | no | FK `tracks`, ON DELETE CASCADE |
| plays | integer | no | Default 0; plays with `listened_ms` ≥ 30,000 |
| listened_ms | bigint | no | Default 0; sum over the day |
| completions | integer | no | Default 0; plays that ended at the track's end |
| skips | integer | no | Default 0; plays ended by a skip |

- Keys and indexes: unique (`day`, `user_id`, `track_id`), NULLS DISTINCT so anonymising two users' rows for the same day and track cannot collide; index (`user_id`, `day` desc); index `track_id`.

### track_stats

| Column | Type | Null | Notes |
|---|---|---|---|
| track_id | uuid | no | Primary key; FK `tracks`, ON DELETE CASCADE |
| play_count | bigint | no | Default 0; plays with at least 30 s listened |
| like_count | bigint | no | Default 0, maintained in the transaction that changes likes (D-084) |
| updated_at | timestamptz | no | Last stats write |
| plays_counted_at | timestamptz | yes | Last play recount, null until recorded (D-084) |

- Rows are created by likes or the nightly job and can remain after the counts drop to zero. The job `listens.nightly` recomputes `play_count` from raw `end` events of 30 s or more plus `listen_daily.plays`. It also reconciles `like_count` (D-042, D-084).
- Like and unlike changes apply only to inserted or deleted rows. Account erasure deletes the account's likes and applies the same decrement. A transaction advisory lock serializes these writes with the recount. Track deletion cascades both likes and stats.

### user_taste

| Column | Type | Null | Notes |
|---|---|---|---|
| user_id | uuid | no | FK `users`, ON DELETE CASCADE |
| model_version | text | no | One vector per embedding model version |
| taste | halfvec(1280) | no | Recency-weighted mean: liked 3, completed 1, skipped -0.5 (D-021) |
| updated_at | timestamptz | no | Written by `refresh_taste` (#25) |

- Keys and indexes: primary key (`user_id`, `model_version`). A model with another dimension gets its own table, like the embeddings.
- The weighted mean is of unit embeddings, each signal halved every 30 days, over the 500 heaviest tracks; a user with no positive weight left has no row. Written by `recs.refresh_taste` (queued by likes and listen batches) and `recs.nightly` (D-058).

### rec_impressions

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint | no | Primary key, identity |
| user_id | uuid | no | FK `users`, ON DELETE CASCADE |
| shelf | text | no | `for_you`, `because_you_listened`, `popular_in_genres` or `more_like_this` (#25) |
| position | integer | no | Not negative |
| track_id | uuid | no | FK `tracks`, ON DELETE CASCADE |
| shown_at | timestamptz | no | |

- Keys and indexes: index (`user_id`, `shown_at`); index `track_id`. Clicks are attributed through the listen `source` (#25): an impression is clicked when the same user starts that track with `source` `recs:<shelf>` within 24 hours (`received_at`). `recs.nightly` deletes rows older than 180 days (D-058).

### onboarding_genres

| Column | Type | Null | Notes |
|---|---|---|---|
| user_id | uuid | no | FK `users`, ON DELETE CASCADE |
| genre | text | no | One of the 15 top-level genres; at least 3 per user (#25) |
| created_at | timestamptz | no | |

- Keys and indexes: primary key (`user_id`, `genre`).

## Moderation

### reports

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key |
| reporter_id | uuid | yes | FK `users`, ON DELETE SET NULL, so the evidence survives without naming a deleted user |
| target_type | text | no | `track`, `comment`, `user` or `playlist`; `user` targets the profile (display name, bio, avatar) |
| target_id | uuid | no | Polymorphic, no foreign key |
| reason | text | no | `copyright`, `abuse`, `spam` or `other` |
| details | text | yes | |
| status | text | no | `open` (default) or `resolved` |
| created_at | timestamptz | no | |
| resolved_at | timestamptz | yes | |
| outcome | text | yes | `action_taken` or `no_action` (a restore) when resolved; checked. Older resolutions may have no stored outcome (D-083). |

- Keys and indexes: index (`status`, `created_at`); index (`target_type`, `target_id`); index `reporter_id`; index (`reporter_id`, `created_at`, `id`) for My reports.

### moderation_actions

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key |
| moderator_id | uuid | yes | FK `users`, ON DELETE SET NULL |
| report_id | uuid | yes | FK `reports`, ON DELETE SET NULL |
| target_type | text | no | As in `reports` |
| target_id | uuid | no | Polymorphic, no foreign key |
| action | text | no | `remove`, `restore`, `clear_profile`, `warn`, `ban`, `suspend` or `uphold_copyright_strike`; `remove` and `restore` apply to tracks, comments and playlists, `clear_profile` clears a user's bio and avatar (#26) |
| note | text | yes | Internal moderation note |
| reason_for_user | character varying(500) | yes | Plain text for the subject of a ban or suspension. Cleared on account deletion (D-083). |
| created_at | timestamptz | no | |

- Keys and indexes: index (`target_type`, `target_id`); index `moderator_id`; index `report_id`.

### strikes

| Column | Type | Null | Notes |
|---|---|---|---|
| id | uuid | no | Primary key |
| user_id | uuid | no | Struck user; FK `users`, ON DELETE CASCADE, after `delete_account` has written the user's `banned_identities` row when needed |
| kind | text | no | `copyright` (default and only value in the MVP) |
| moderation_action_id | uuid | yes | FK `moderation_actions`, ON DELETE SET NULL |
| upheld_at | timestamptz | no | |

- Keys and indexes: index `user_id`; index `moderation_action_id`.
- Rule: the third upheld copyright strike sets `users.upload_banned` (D-029).

### banned_identities

Keeps the repeat-infringer rule working after an account is deleted (D-029).

| Column | Type | Null | Notes |
|---|---|---|---|
| email_sha256 | text | no | Primary key; lower-case hex SHA-256 of the normalised email (trimmed, lower-cased) |
| reason | text | no | `copyright_strikes`, `ban` or `suspension` |
| strike_count | integer | no | Default 0; upheld copyright strikes at deletion |
| created_at | timestamptz | no | |
| expires_at | timestamptz | yes | Set exactly when `reason = 'suspension'`: the end of the suspension; the row stops counting then and the daily suspension job deletes it (0015, D-083) |

- Written by `delete_account` when the user had at least one upheld strike or a permanent ban, or was suspended (until the suspension's end); holds no other personal data and no foreign key. A strike or a ban turns a suspension's row into a lasting one.
- Registration and Google sign-in hash the normalised email and refuse a match with the same generic error as other refusals.

### audit_log

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint | no | Primary key, identity |
| actor_id | uuid | yes | FK `users`, ON DELETE SET NULL |
| action | text | no | Every moderation and admin action (#26) |
| target_type | text | yes | |
| target_id | uuid | yes | |
| details | jsonb | yes | |
| created_at | timestamptz | no | |

- Keys and indexes: index `actor_id`; index `created_at`. Retention is not decided.

## Queue

The job queue is [Procrastinate](https://procrastinate.readthedocs.io/) 3.12 (D-015, D-035): migration `0003_procrastinate_queue.py` drops the baseline's unused own `jobs` table and installs Procrastinate's schema from `backend/src/watify/migrations/sql/procrastinate-3.12.0.sql`, unchanged. These tables belong to Procrastinate: Watify code reads and writes them only through `watify.queue` and Procrastinate's API, never with its own SQL writes. Besides the tables, the schema has the enum types `procrastinate_job_status`, `procrastinate_job_event_type` and `procrastinate_lock_mode`, the composite type `procrastinate_job_to_defer_v2`, the `procrastinate_*` functions and the triggers that write `procrastinate_events` and send the LISTEN/NOTIFY wake-ups. Its column types are Procrastinate's (`bigserial` ids, Postgres enums), not D-033's conventions.

### procrastinate_jobs

One row per job.

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint | no | Primary key (`bigserial`) |
| queue_name | character varying(128) | no | Watify tasks use `default` |
| task_name | character varying(128) | no | The job kind, for example `search.reindex_owner_tracks` |
| priority | integer | no | Default 0 |
| lock | text | yes | Jobs sharing a lock never run at the same time |
| lock_mode | procrastinate_lock_mode | no | `ordered` (default) or `mutex` |
| queueing_lock | text | yes | `<kind>:<idempotency key>`; unique among `todo` jobs |
| args | jsonb | no | The payload, passed to the task as keyword arguments |
| status | procrastinate_job_status | no | `todo` (default), `doing`, `succeeded`, `failed`, `cancelled`, `aborting` (unused), `aborted`; `failed` is visible to admins with a retry action |
| scheduled_at | timestamptz | yes | Not before this time; set for retries (exponential backoff with jitter, `watify.queue.Backoff`) |
| attempts | integer | no | Default 0; counts runs (a run cut short by a dead worker included), so a job that failed after 2 retries has 3; the retry limit is per kind, in code |
| abort_requested | boolean | no | Default false |
| worker_id | bigint | yes | References `procrastinate_workers`, `ON DELETE SET NULL`; a `doing` job without a live worker is retried by the worker |

- Keys and indexes: unique `procrastinate_jobs_queueing_lock_idx_v1` on `queueing_lock` where `status = 'todo'`; unique `procrastinate_jobs_lock_idx_v1` on `lock` where `status = 'doing'`; `procrastinate_jobs_todo_doing_lock_idx_v1`, `procrastinate_jobs_priority_idx_v1`, `procrastinate_jobs_queue_name_idx_v1`, `idx_procrastinate_jobs_worker_not_null`.
- Finished jobs (`succeeded`, `cancelled`, `aborted`) older than a week are deleted by the periodic `queue.prune_finished_jobs` job; `failed` jobs stay.

### procrastinate_events

The history of each job: one row per state change.

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint | no | Primary key (`bigserial`) |
| job_id | bigint | no | References `procrastinate_jobs`, `ON DELETE CASCADE` |
| type | procrastinate_job_event_type | yes | `deferred`, `started`, `deferred_for_retry`, `failed`, `succeeded`, `cancelled`, `abort_requested`, `aborted`, `scheduled`, `retried` |
| at | timestamptz | yes | Default `now()` |

### procrastinate_periodic_defers

Procrastinate's own periodic tasks. Watify does not use them: periodic jobs come from `POST /internal/cron`, because the worker is not always running.

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint | no | Primary key (`bigserial`) |
| task_name | character varying(128) | no | |
| defer_timestamp | bigint | yes | |
| job_id | bigint | yes | References `procrastinate_jobs` |
| periodic_id | character varying(128) | no | Default `''` |

### procrastinate_workers

Running workers and their heartbeats (every 10 s).

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint | no | Primary key, identity |
| last_heartbeat | timestamptz | no | Default `now()`; a worker silent for 30 s counts as dead |

## Search

`tracks.search_document` is a `tsvector` with the `simple` configuration over unaccented text (D-020):

| Weight | Source |
|---|---|
| A | `tracks.title` |
| B | `users.display_name` of the owner |
| C | `tracks.tags` |
| C | Effective genre and style: `track_overrides.genre` / `style` where set, else `top_genre` / `top_style` of the newest `track_analysis` row whose `model_version` is the active one; no style when `track_overrides.style_cleared` is true |

- It is not a GENERATED column, because it reads other tables. One SQL function, `refresh_search_document(track_ids uuid[], active_model_version text) RETURNS integer`, recomputes it for the given tracks and returns how many rows it updated. Write paths (track edits, analysis results, overrides) call it in their own transaction through `watify.search_index.refresh_search_documents`.
- Reindex task (`watify.search_index`, registered with the queue in #5): `reindex_owner_tracks` after a display-name change, `reindex_all_tracks` in keyset batches after an analyzer switch.
- `immutable_unaccent(text)` wraps `unaccent('public.unaccent', text)` as IMMUTABLE so it can be used in tsvector expressions; queries unaccent their input the same way: `search_document @@ websearch_to_tsquery('simple', immutable_unaccent(:q))`.
- Typos: GIN trigram indexes on `tracks.title` and `users.display_name` (`gin_trgm_ops`, plain columns, 0001) and on `immutable_unaccent(title)` and `immutable_unaccent(display_name)` (0006); `GET /search` uses the unaccented ones with `<%` (word similarity, threshold 0.25 per transaction). See [search.md](search.md).

## Delete behaviour summary

| When | What happens | Source |
|---|---|---|
| User deletes their account | Status `deleted`, refresh tokens revoked, `delete_account` job removes the storage prefixes of the user's tracks, then removes the user's likes, updates their counts and deletes the `users` row: tracks, playlists, comments, follows, blocks, impressions, taste, onboarding, identities, tokens, terms acceptances and strikes cascade; `listen_events`, `listen_daily`, `reports.reporter_id`, `moderation_actions.moderator_id`, `playlists.removed_by` and `audit_log.actor_id` are set to null | plan.md § 6, D-029, #16 |
| User with an upheld strike or a permanent ban deletes their account | As above, plus one `banned_identities` row (hashed email, reason, strike count) written before the `users` row goes | plan.md § 10, D-029, #16, #26 |
| A track is deleted | Its files, analysis, embedding, override, stats, likes, playlist entries, comments, listen events, daily roll-ups and impressions cascade; tracks that named it as `matched_track_id` keep their row with the key set to null | #6 |
| Moderator removes a track, comment or playlist | Status `removed` or `removed_at` set; restorable; hidden by the visibility helper | plan.md § 10, #26 |
| Moderator clears a profile | `bio` and `avatar_key` set to null, avatar object deleted, `profile_cleared_at` set, action in `audit_log` | plan.md § 10, #26 |
| Listen events turn 180 days old | Rolled up into `listen_daily`, then deleted | plan.md § 7, #18 |
| Track analysis succeeds or exhausts retries | `original` object expires after one hour on success or seven days on terminal failure. Its `track_files` row stays with `storage_key` cleared and `object_deleted_at` set. | D-016, D-051, D-090 |
| Draft whose file never arrived | Draft row and objects removed after 24 hours by the periodic job `tracks.delete_stale_drafts`, which first finishes drafts whose file did arrive | #9, D-037, D-074 |
| Owner discards a draft | Draft row and objects deleted at once; a `discarded_uploads` row stays for a day, then the prefix is deleted once more | D-075 |
| Upload rejected (at `complete` or by the worker) | Every object of the track deleted; status `rejected`; the `original` row stays with `storage_key` cleared and `object_deleted_at` set, other file rows deleted | #9, D-037 |
