# D-014. PostgreSQL with pgvector, pg_trgm, unaccent and citext

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

Under 10k tracks, one database can hold rows, full-text search and vectors. Neon, local Docker and a later VPS must run the same major version.

## Decision

PostgreSQL 18 if Neon offers it when the project is created, otherwise 17; local, CI and VPS use the `pgvector/pgvector` image of the same major. Extensions: vector (embeddings as `halfvec` with HNSW indexes), pg_trgm, unaccent, citext. Schema changes only through Alembic.

## Reason

pgvector covers up to about 1M tracks with one vector per track; halfvec halves storage, which matters inside Neon Free's 1 GB; one datastore keeps the VPS move a pg_dump/pg_restore.

## Alternatives considered

- Dedicated vector DB (Qdrant): a second system to sync, not needed below 5-10M vectors
- MySQL/MongoDB

## Consequences

- Embedding columns have a fixed dimension per model; a new model version gets its own column or table and its own HNSW index (D-005 backfill).

## Sources

- [results/audio-ml-researcher.md](../../results/audio-ml-researcher.md)
- [results/stack-researcher.md](../../results/stack-researcher.md)
- <https://github.com/pgvector/pgvector>
