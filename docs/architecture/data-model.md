# Data model

> **Initial design; issue #6 makes this match the real migration.** The table list comes from [plan.md § 3](../../plan.md); column details come from the plan and the issue bodies in [the approved split](../plan/issues.md). When the Alembic baseline lands, #6 rewrites this file to the exact tables and columns.

One PostgreSQL database (18, or 17 if Neon does not offer 18) with the extensions `vector`, `pg_trgm`, `unaccent` and `citext` holds accounts, tracks, analysis, embeddings, search indexes, social data, behaviour logs, moderation and the job queue (D-014, D-015, D-020). Schema changes go only through Alembic, expand then contract ([AGENTS.md](../../AGENTS.md)).

## Conventions

| Topic | Rule | Source |
|---|---|---|
| Primary keys | UUIDv7 for every id exposed in the API; `bigint` identity for append-only logs | #6 |
| Timestamps | `timestamptz` with `now()` defaults | #6 |
| Status columns | Postgres enums or check constraints | #6 |
| Foreign keys | Explicit `ON DELETE` on every key, chosen so account deletion (#16) leaves no row referencing the user except anonymised listen events and `listen_daily` rows; `banned_identities` keeps only a hashed email, no key | #6, #16 |
| Column names | **Bold** = named in `plan.md § 3` or an issue body; plain = proposal for #6 to confirm | this document |
| Embeddings | `halfvec(n)` with an HNSW index, one table per embedding model | D-014, #6 |

## Entity-relationship diagram

```mermaid
erDiagram
  users ||--o{ auth_identities : "signs in with"
  users ||--o{ refresh_tokens : holds
  users ||--o{ email_tokens : receives
  users ||--o{ terms_acceptances : accepts
  users ||--o{ tracks : owns
  tracks ||--o{ track_files : stores
  tracks ||--o{ track_analysis : "analysed as"
  tracks ||--o| track_embeddings_model : "embedded as"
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
  users ||--o{ user_taste : has
  users ||--o{ rec_impressions : sees
  tracks ||--o{ rec_impressions : "shown in"
  users ||--o{ onboarding_genres : picks
  users |o--o{ reports : files
  reports |o--o{ moderation_actions : "resolved by"
  users |o--o{ moderation_actions : takes
  users ||--o{ strikes : receives
  users |o--o{ audit_log : "acts in"
  users |o--o{ listen_daily : "rolled up, null once anonymised"
  tracks ||--o{ listen_daily : "rolled up"
  banned_identities {
    text email_sha256
    text reason
    int strike_count
  }
  jobs {
    uuid id
    text kind
    jsonb payload
    text status
  }
```

`track_embeddings_model` stands for one `track_embeddings_<model>` table per embedding model. `jobs` and `banned_identities` have no foreign keys.

## Accounts

### users

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid (v7) | no | Primary key |
| **email** | citext | no | Unique; case-insensitive |
| email_verified_at | timestamptz | yes | Set by `/auth/verify` |
| password_hash | text | yes | argon2id (D-022); null for Google-only accounts |
| **display_name** | text | no | Shown as artist name; trigram-indexed |
| **bio** | text | yes | Profile field (plan.md § 6) |
| avatar_key | text | yes | Storage key of the avatar (key layout not in plan.md § 4 yet) |
| **role** | enum `user`, `admin` | no | Admin role gates `/admin/*` (#26); set only by the CLI `python -m watify.admin promote <email>`, which writes an `audit_log` row; no endpoint changes it |
| **status** | enum `active`, `banned`, `deleted` | no | `deleted` blocks login while `delete_account` runs (#16) |
| **upload_banned** | boolean | no | Set by the third upheld copyright strike (#26) |
| profile_cleared_at | timestamptz | yes | Set when an admin clears the bio and avatar (#26); the action is in `audit_log` |
| created_at, updated_at | timestamptz | no | |

- Keys and indexes: unique `email`; GIN trigram index on `display_name` (D-020, #6).
- On delete: the `delete_account` job removes content first and deletes this row last; dependent keys below cascade or set null.

### auth_identities

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| **user_id** | uuid FK users | no | |
| **provider** | text | no | `google` in the MVP |
| **subject** | text | no | Google `sub` claim |
| created_at | timestamptz | no | |

- Keys and indexes: unique (`provider`, `subject`); index `user_id`.
- On delete of user: CASCADE.

### refresh_tokens

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| **user_id** | uuid FK users | no | |
| **token_hash** | bytea | no | Hash of a random 256-bit value; the raw value is never stored (D-022) |
| **family_id** | uuid | no | All rotations of one login share it; reuse revokes the family |
| **expires_at** | timestamptz | no | 30 days after issue |
| used_at | timestamptz | yes | Set when rotated |
| **revoked_at** | timestamptz | yes | Logout, family revocation, account deletion |
| created_at | timestamptz | no | |

- Keys and indexes: unique `token_hash`; index `family_id`; index `user_id`.
- On delete of user: CASCADE. Expired rows are removed by the cleanup job (proposal).

### email_tokens

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| **user_id** | uuid FK users | no | |
| purpose | enum `verify`, `reset`, `email_change` | no | |
| token_hash | bytea | no | Single-use, stored hashed (#14) |
| new_email | citext | yes | Only for `email_change` (#16) |
| expires_at | timestamptz | no | 24 hours for verification (plan.md § 6) |
| used_at | timestamptz | yes | |

- Keys and indexes: unique `token_hash`; index `user_id`.
- On delete of user: CASCADE.

### terms_acceptances

| Column | Type | Null | Notes |
|---|---|---|---|
| **user_id** | uuid FK users | no | |
| **terms_version** | text | no | Version served by `GET /legal/{doc}` (#27) |
| accepted_at | timestamptz | no | |

- Keys and indexes: primary key (`user_id`, `terms_version`).
- On delete of user: CASCADE.

## Tracks

### tracks

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key; also the storage prefix `tracks/{track_id}/` |
| **owner_id** | uuid FK users | no | Uploader |
| **title** | text | no | Trigram-indexed |
| **description** | text | yes | |
| **tags** | text[] | no | Default empty |
| **status** | enum `draft`, `uploaded`, `processing`, `ready`, `published`, `rejected`, `failed`, `held_for_review`, `removed` | no | Changed only by the state machine module (#9) |
| status_reason | text | yes | Rejection or hold reason (#10, #12) |
| **visibility** | enum `public`, `private` | no | Values to confirm in #9 |
| **duration** | integer (ms) | yes | From ffprobe |
| **published_at** | timestamptz | yes | Feed and "new" sort key |
| **matched_track_id** | uuid FK tracks | yes | Duplicate evidence (#12) |
| search_document | tsvector | no | `simple` config through an immutable unaccent wrapper over title, uploader display name, tags and effective genre and style; maintained by `refresh_search_document(track_ids)` and a reindex task, not a GENERATED column (D-020, #6) |
| created_at, updated_at | timestamptz | no | |

- Keys and indexes: GIN on `search_document`; GIN trigram on `title`; btree (`status`, `published_at` desc, `id`) for keyset feeds and browse; index `owner_id`.
- On delete of user: CASCADE (the deletion job also deletes the storage prefix). `matched_track_id`: SET NULL. Moderation removal is the `removed` status, not a delete, so it can be restored.
- D-020 indexes the uploader display name and genre labels, which live in `users`, `track_analysis` and `track_overrides`; a GENERATED column cannot read them, so the write paths call `refresh_search_document(track_ids)` and a reindex task runs after display-name changes and analyzer switches (resolved 2026-11-22 after the docs review).

### track_files

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| **track_id** | uuid FK tracks | no | |
| **kind** | enum `original`, `stream`, `cover`, `peaks` | no | |
| variant | text | yes | Cover size `512` or `256` |
| storage_key | text | yes | `tracks/{track_id}/original`, `stream.m4a`, `peaks.json`, `cover-{size}.webp` (plan.md § 4); cleared when the object is deleted (originals after 7 days) |
| **size** | bigint | no | Bytes |
| **checksum** | text | yes | SHA-256; for `original` it is the exact-duplicate key (D-019) |
| fingerprint | int[] | yes | Chromaprint raw fingerprint (`fpcalc -raw`) on the `original` row; a property of the file, kept across re-analysis (D-019, #12) |
| object_deleted_at | timestamptz | yes | Set when the object is removed; the row stays so checksum and fingerprint keep working for duplicate detection |
| delete_after | timestamptz | yes | Originals: 7 days after success (D-016) |
| created_at | timestamptz | no | |

- Keys and indexes: unique `storage_key` (where not null); index (`track_id`, `kind`); index `checksum`.
- On delete of track: CASCADE; the objects are removed by `delete_prefix` in the same job.

## Analysis

### track_analysis

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| **track_id** | uuid FK tracks | no | |
| **analyzer** | text | no | For example `essentia` |
| **model_id** | text | no | |
| **model_version** | text | no | Matched against `ACTIVE_ANALYZER_VERSION` |
| **bpm** | real | yes | |
| **bpm_confidence** | real | yes | |
| **octave_flag** | boolean | no | Half or double time suspected |
| **key** | text | yes | |
| **scale** | text | yes | `major` or `minor` |
| **loudness_lufs** | real | yes | Integrated loudness |
| **genres** | jsonb | no | Top-3 Discogs styles with scores |
| **top_genre** | text | yes | One of the 15 top-level genres |
| **top_style** | text | yes | |
| acoustid_match | jsonb | yes | Matched recording metadata as evidence (#12) |
| analysis_ms | integer | yes | Timing per track (#11) |
| created_at | timestamptz | no | |

- Keys and indexes: unique (`track_id`, `analyzer`, `model_version`); index (`model_version`, `top_genre`); index (`model_version`, `bpm`).
- On delete of track: CASCADE. Rows of older versions stay until a later contract migration drops them (D-005, #13).

### `track_embeddings_<model>`

| Column | Type | Null | Notes |
|---|---|---|---|
| **track_id** | uuid FK tracks | no | Primary key |
| model_version | text | no | |
| **embedding** | halfvec(n) | no | n = Discogs-EffNet embedding size; the size was unconfirmed in research and is fixed by #6 and #11 |
| created_at | timestamptz | no | |

- Keys and indexes: HNSW index with cosine distance (#24) on `embedding`.
- On delete of track: CASCADE. A new model or dimension gets a new table and index (D-014, #13).

### track_overrides

| Column | Type | Null | Notes |
|---|---|---|---|
| **track_id** | uuid FK tracks | no | Primary key |
| **genre** | text | yes | |
| **style** | text | yes | |
| **bpm** | real | yes | Includes the result of the ×2 and ÷2 actions |
| created_at, updated_at | timestamptz | no | |

- Effective genre and BPM = this row if present, else the active analysis (plan.md § 8). Kept as labelled data for a future classifier (plan.md § 5).
- On delete of track: CASCADE.

## Social

### likes

| Column | Type | Null | Notes |
|---|---|---|---|
| **user_id** | uuid FK users | no | |
| **track_id** | uuid FK tracks | no | |
| created_at | timestamptz | no | Recency weight for the taste vector |

- Keys and indexes: primary key (`user_id`, `track_id`); index `track_id`.
- On delete of user or track: CASCADE.

### playlists

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| **owner_id** | uuid FK users | no | |
| title | text | no | |
| **visibility** | enum `public`, `private` | no | Reports apply to public playlists (#19) |
| removed_at | timestamptz | yes | Moderation removal; restorable (#26) |
| removed_by | uuid FK users | yes | Admin who removed it; SET NULL when that admin is deleted |
| created_at, updated_at | timestamptz | no | |

- Cover: derived from the first tracks' covers (plan.md § 7); stored or computed is open.
- A playlist with `removed_at` set is hidden from everyone but its owner by the visibility helper.
- On delete of user: CASCADE.

### playlist_tracks

| Column | Type | Null | Notes |
|---|---|---|---|
| **playlist_id** | uuid FK playlists | no | |
| **position** | integer | no | Contiguous; reorder runs in one transaction (#19) |
| **track_id** | uuid FK tracks | no | |
| added_at | timestamptz | no | |

- Keys and indexes: primary key (`playlist_id`, `position`), deferrable for reorders; index `track_id`.
- On delete of playlist or track: CASCADE. Open: a cascaded track delete leaves a gap in positions; a renumbering step is needed.

### follows

| Column | Type | Null | Notes |
|---|---|---|---|
| **follower_id** | uuid FK users | no | |
| **followee_id** | uuid FK users | no | Check: not equal to `follower_id` |
| created_at | timestamptz | no | |

- Keys and indexes: primary key (`follower_id`, `followee_id`); index `followee_id`.
- On delete of either user: CASCADE.

### comments

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| **track_id** | uuid FK tracks | no | |
| **author_id** | uuid FK users | no | |
| **parent_id** | uuid FK comments | yes | One level of replies only (enforced in the API) |
| body | text | no | Passed through the word filter (D-029) |
| removed_at | timestamptz | yes | Moderation removal |
| created_at, edited_at | timestamptz | | |

- Keys and indexes: index (`track_id`, `created_at`, `id`) for keyset lists; index `author_id`.
- On delete of track or author: CASCADE; on delete of parent: CASCADE (open question: this also deletes other users' replies under a deleted user's comment).

### blocks

| Column | Type | Null | Notes |
|---|---|---|---|
| **blocker_id** | uuid FK users | no | |
| **blocked_id** | uuid FK users | no | |
| created_at | timestamptz | no | |

- Keys and indexes: primary key (`blocker_id`, `blocked_id`); index `blocked_id` (blocks apply in both directions).
- On delete of either user: CASCADE.

## Behaviour

### listen_events

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint identity | no | Primary key |
| **user_id** | uuid FK users | yes | Set to null when the account is deleted (anonymised) |
| **track_id** | uuid FK tracks | no | |
| **event** | enum `start`, `end` | no | One `start` and one `end` per play; no periodic progress events |
| **position_ms** | integer | no | |
| listened_ms | integer | yes | Set on `end` (completion, skip, stop or app close); a play counts at 30,000 ms or more. A `start` with no `end` after 24 hours is closed by the nightly job |
| **source** | text | no | `search`, `playlist`, `recs:<shelf>`, `feed`, `track` (#18) |
| **client_event_id** | uuid | no | Idempotency key from the client |
| occurred_at | timestamptz | no | Client time |
| received_at | timestamptz | no | |

- Keys and indexes: unique (`user_id`, `client_event_id`); index (`user_id`, `occurred_at` desc); index `track_id`.
- On delete of user: SET NULL (D-029, #16). On delete of track: CASCADE (proposal; open whether to keep anonymous counts).
- Retention: rows older than 180 days roll up into `listen_daily` and are then deleted by the nightly job, so the table stays small on Neon's free storage (D-006, #18).

### listen_daily

| Column | Type | Null | Notes |
|---|---|---|---|
| **day** | date | no | UTC day of `occurred_at` |
| **user_id** | uuid FK users | yes | Null once the account is deleted (anonymised) |
| **track_id** | uuid FK tracks | no | |
| **plays** | integer | no | Plays with `listened_ms` ≥ 30,000 |
| **listened_ms** | bigint | no | Sum over the day |
| **completions** | integer | no | Plays that ended at the track's end |
| **skips** | integer | no | Plays ended by a skip |

- Keys and indexes: unique (`day`, `user_id`, `track_id`); index (`user_id`, `day` desc).
- On delete of user: SET NULL. On delete of track: CASCADE.

### track_stats

| Column | Type | Null | Notes |
|---|---|---|---|
| **track_id** | uuid FK tracks | no | Primary key |
| play_count | bigint | no | Plays with at least 30 s listened |
| like_count | bigint | no | |
| updated_at | timestamptz | no | Written by the stats job (#18) |

- On delete of track: CASCADE.

### user_taste

| Column | Type | Null | Notes |
|---|---|---|---|
| **user_id** | uuid FK users | no | |
| model_version | text | no | One vector per embedding model |
| taste | halfvec(n) | no | Recency-weighted mean: liked 3, completed 1, skipped -0.5 (D-021) |
| updated_at | timestamptz | no | Written by `refresh_taste` (#25) |

- Keys and indexes: primary key (`user_id`, `model_version`).
- On delete of user: CASCADE.

### rec_impressions

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint identity | no | Primary key |
| **user_id** | uuid FK users | no | |
| **shelf** | text | no | `for_you`, `because_you_listened`, `popular_in_genres` (#25); a value for "More like this" is a proposal |
| **position** | integer | no | |
| **track_id** | uuid FK tracks | no | |
| shown_at | timestamptz | no | |

- Keys and indexes: index (`user_id`, `shown_at`).
- On delete of user or track: CASCADE. Clicks are attributed through listen `source` (#25).

### onboarding_genres

| Column | Type | Null | Notes |
|---|---|---|---|
| **user_id** | uuid FK users | no | |
| **genre** | text | no | One of the 15 top-level genres; at least 3 per user (#25) |
| created_at | timestamptz | no | |

- Keys and indexes: primary key (`user_id`, `genre`).
- On delete of user: CASCADE.

## Moderation

### reports

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| **reporter_id** | uuid FK users | yes | |
| **target_type** | enum `track`, `comment`, `user`, `playlist` | no | `user` targets the user profile (display name, bio, avatar) |
| **target_id** | uuid | no | Polymorphic, no foreign key |
| **reason** | enum `copyright`, `abuse`, `spam`, `other` | no | |
| **details** | text | yes | |
| status | enum `open`, `resolved` | no | |
| created_at, resolved_at | timestamptz | | |

- Keys and indexes: index (`status`, `created_at`); index (`target_type`, `target_id`).
- On delete of reporter: SET NULL, so moderation evidence survives without naming the user.

### moderation_actions

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| moderator_id | uuid FK users | yes | |
| report_id | uuid FK reports | yes | |
| target_type, target_id | enum, uuid | no | |
| **action** | enum `remove`, `restore`, `clear_profile`, `warn`, `ban`, `uphold_copyright_strike` | no | `remove` and `restore` apply to tracks, comments and playlists; `clear_profile` clears a user's bio and avatar (#26) |
| note | text | yes | |
| created_at | timestamptz | no | |

- On delete of moderator: SET NULL; of report: SET NULL.

### strikes

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| **user_id** | uuid FK users | no | Struck user |
| kind | enum `copyright` | no | Other kinds are not in the MVP |
| moderation_action_id | uuid FK moderation_actions | yes | |
| upheld_at | timestamptz | no | |

- Rule: the third upheld copyright strike sets `users.upload_banned` (D-029).
- On delete of user: CASCADE, after `delete_account` has written the user's `banned_identities` row when needed.

### banned_identities

Keeps the repeat-infringer rule working after an account is deleted (D-029).

| Column | Type | Null | Notes |
|---|---|---|---|
| **email_sha256** | text | no | Primary key; SHA-256 hex of the normalised email (trimmed, lower-cased) |
| **reason** | enum `copyright_strikes`, `ban` | no | |
| **strike_count** | integer | no | Upheld copyright strikes at deletion |
| created_at | timestamptz | no | |

- Written by `delete_account` when the user had at least one upheld strike or `status = banned`; holds no other personal data.
- Registration and Google sign-in hash the normalised email and refuse a match with the same generic error as other refusals.

### audit_log

| Column | Type | Null | Notes |
|---|---|---|---|
| id | bigint identity | no | Primary key |
| **actor_id** | uuid FK users | yes | |
| **action** | text | no | Every moderation and admin action (#26) |
| target_type, target_id | text, uuid | yes | |
| details | jsonb | yes | |
| created_at | timestamptz | no | |

- On delete of actor: SET NULL. Retention is not decided.

## Queue

### jobs (only if Procrastinate is not used)

| Column | Type | Null | Notes |
|---|---|---|---|
| **id** | uuid | no | Primary key |
| **kind** | text | no | Task name, for example `process_track` |
| **payload** | jsonb | no | |
| idempotency_key | text | yes | Explicit per task (#5) |
| **status** | enum `queued`, `running`, `done`, `failed` | no | `failed` is visible to admins with a retry action |
| **attempts** | integer | no | Max per kind |
| **run_after** | timestamptz | no | Exponential backoff with jitter |
| **locked_by** | text | yes | Worker id |
| **locked_at** | timestamptz | yes | Stale locks are recovered after a timeout |
| **last_error** | text | yes | |
| created_at | timestamptz | no | |

- Keys and indexes: partial index on (`run_after`) where `status = 'queued'`; unique (`kind`, `idempotency_key`).
- Consumed with `SELECT ... FOR UPDATE SKIP LOCKED` (D-015). If the spike (#3) confirms Procrastinate, its own tables replace this one.

## Delete behaviour summary

| When | What happens | Source |
|---|---|---|
| User deletes their account | Status `deleted`, refresh tokens revoked, `delete_account` job removes tracks (rows and storage prefixes), playlists, comments, likes, follows, blocks, impressions, taste, onboarding, identities and tokens, sets `listen_events.user_id` to null, then deletes the `users` row | plan.md § 6, D-029, #16 |
| User with an upheld strike or a ban deletes their account | As above, plus one `banned_identities` row (hashed email, reason, strike count) written before the `users` row goes | plan.md § 10, D-029, #16, #26 |
| Moderator removes a track, comment or playlist | Status `removed` or `removed_at` set; restorable; hidden by the visibility helper | plan.md § 10, #26 |
| Moderator clears a profile | `bio` and `avatar_key` set to null, avatar object deleted, `profile_cleared_at` set, action in `audit_log` | plan.md § 10, #26 |
| Listen events turn 180 days old | Rolled up into `listen_daily`, then deleted | plan.md § 7, #18 |
| Track processing succeeds | `original` object deleted after 7 days; its `track_files` row stays with `storage_key` cleared and `object_deleted_at` set, keeping checksum and fingerprint for duplicate detection | D-016, D-019, #10 |
| Draft never completed | Draft row and objects removed after 24 hours | #9 |
