# D-032. Schema conventions for the Alembic baseline

- Status: proposed
- Date: 2026-12-03
- Decided by: worker for #6 (claude-code); waiting for the user's review
- Log: [decisions log](../decisions-log.md)

## Context

Issue #6 creates schema v1 (plan.md § 3) and leaves some choices open: enums or check constraints for status columns, how UUIDv7 ids are generated, the embedding dimension, the signature of the search refresh function, and what to do about the queue table while the spike (#3) has not decided between Procrastinate and an own table. Every later migration follows what the baseline does, so these choices are written down once.

## Decision

- **PostgreSQL 18 is required.** Primary keys the API exposes are `uuid` with default `uuidv7()`, built into PostgreSQL 18; Neon runs 18.7 (checked 2026-12-03, #3) and CI uses `pgvector/pgvector:pg18`. Append-only logs use `bigint` identity keys.
- **Status-like columns are `text` with a check constraint** listing the allowed values, not Postgres enums.
- **Constraint and index names are PostgreSQL's own defaults** (`<table>_pkey`, `<table>_<column>_fkey`, `<table>_<columns>_key`, `<table>_<columns>_idx`), checks `<table>_<name>_check`, through `watify.db.NAMING_CONVENTION`.
- **Embeddings are `halfvec(1280)`**, the Discogs-EffNet (`discogs-effnet-bs64`) embedding size, in `track_embeddings_discogs_effnet` with an HNSW `halfvec_cosine_ops` index; `user_taste.taste` has the same dimension.
- **`refresh_search_document(track_ids uuid[], active_model_version text)`** takes the active analyzer version as an argument, because `ACTIVE_ANALYZER_VERSION` is configuration (D-006), not data. Write paths and the reindex task call it through `watify.search_index`.
- **The baseline creates the own `jobs` table** (D-015's fallback, columns from #5). If the spike picks Procrastinate, #5 replaces it with Procrastinate's schema in its own migration.
- **Migrations are written by hand** in `backend/src/watify/migrations/versions/`, numbered `0001`, `0002`, ..., and ship inside the `watify` package so the API image can run them. Autogenerate is refused while `watify.db.metadata` holds no tables, because it would drop the whole schema.
- **`docs/architecture/data-model.md` is checked by a test**: every `### table` heading and its column rows (name, type, nullability) must equal the migrated database.

## Reason

- Check constraints change with one `DROP CONSTRAINT` and `ADD CONSTRAINT ... NOT VALID` plus `VALIDATE`, which fits expand/contract; an enum value cannot be removed, and a new one cannot be used in the transaction that adds it.
- Default names keep migrations, models and `psql` output in agreement without looking anything up.
- `uuidv7()` as the column default means ids are time-ordered (good for btree locality and keyset pagination) for every writer, including raw SQL and admin scripts.
- The hand-written baseline is reviewable line by line, and the doc test keeps the documented schema from drifting.

## Alternatives considered

- Postgres enums for status columns (stricter types, but hard to change in expand/contract)
- UUIDv7 generated in Python with `uuid.uuid7()` (Python 3.14): works on PostgreSQL 17, but leaves raw SQL inserts without a default
- `refresh_search_document(track_ids)` reading the active version from a settings table (a second source of truth for configuration)
- Leaving the queue table to #5 (#5 depends on #6, and the plan lists the queue in schema v1)

## Consequences

- Falling back to PostgreSQL 17 (D-014) would need a `uuidv7()` function created by a migration.
- The 1280 dimension comes from the Essentia model documentation; #11 confirms it when it loads the model, and a different size is fixed by a new migration before any embedding is stored.
- A model with another embedding dimension gets a new `track_embeddings_<model>` table and, for taste vectors, a new table or column (D-014).
- Every schema change edits `data-model.md` in the same pull request, or CI fails.

## Sources

- [plan.md § 3](../../plan.md), issue #6
- <https://www.postgresql.org/docs/18/functions-uuid.html>
- <https://essentia.upf.edu/models.html> (Discogs-EffNet embeddings)
- <https://github.com/pgvector/pgvector> (halfvec, HNSW)
