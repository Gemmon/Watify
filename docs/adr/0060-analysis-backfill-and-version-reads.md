# D-060. Analysis backfill from streams, one version-aware read module, embeddings keyed by version

- Status: accepted
- Date: 2026-12-07
- Decided by: the owner at review (2026-12-10), on the worker's proposal (#13)
- Log: [decisions log](../decisions-log.md)

## Context

#13 must let a new analyzer version (and later a new embedding dimension) run beside the old one and take over by changing `ACTIVE_ANALYZER_VERSION`. Analysis rows are already unique per (track, analyzer, version) and every reader (search and browse through `watify.search.service`, More like this and For you through `watify.recs`) already binds `model_version`, but each wrote its own SQL fragment and `track_embeddings_discogs_effnet` was keyed by `track_id` alone, so a second version would have overwritten the first. Originals are deleted 7 days after the first analysis (D-016), so a backfill cannot rely on them.

## Decision

- **Reads.** `watify.analysis.reads` is the one place that says how readers pick a version: `active_version(settings)`, `ANALYSIS_LATERAL` (the join to the newest analysis row of the bound `:model_version`, used by search, browse and For you), `analysis_for_tracks`, and `EMBEDDING_TABLE` / `HNSW_INDEX` (used by More like this, For you, taste and the evaluation).
- **Migration 0009.** The embedding table's primary key becomes (`track_id`, `model_version`); the embedding upsert conflicts on that pair. Rows of two versions coexist; the HNSW index is unchanged, and the iterative scan with the `model_version` filter (D-050) already copes with rows of another version in the index.
- **Backfill.** `analysis.backfill` (`backfill_analysis(version, batch_size)`) analyses tracks with a stream and no row or recorded failure of `version`, from `stream.m4a`, with the original's stored pass-1 loudness; one batch per job, the job queues the next while tracks remain (one waiting job per version). There is no cursor, so it is resumable and idempotent. A failing track gets a `track_analysis_failures` row of that version and is skipped. Search documents are refreshed only when `version` is the active one.
- **Trigger.** `POST /admin/analysis/backfill` (`version`, `batch_size` 1 to 500, default 50), admin role only, 202; 422 for a version the registry does not know.
- **New embedding dimension.** A new table (and taste table) with its own HNSW index, created empty by an expand migration, filled by the backfill, switched by `ACTIVE_ANALYZER_VERSION`, the old table dropped a release later; written down in [embedding-dimensions](../operations/embedding-dimensions.md). No such migration exists yet.

## Reason

One module means a reader cannot quietly keep reading the old version after the switch, and the test of the switch covers all of them at once. The stream is the only audio that is kept for every track; analysing the AAC stream gives a vector of the same family, close enough to compare within one version (every track of the new version comes from the same source). Keying by version is the smallest change that lets versions coexist, and the switch stays a configuration change that can be reverted.

## Consequences

- The previous release's embedding upsert (`ON CONFLICT (track_id)`) fails between the migration and the new code; the analysis job is retried by the queue and nothing is lost. This bends the expand-then-contract rule for one table: keeping a unique index on `track_id` alone would forbid the coexistence the issue asks for.
- Tracks analysed from the stream differ slightly from the same tracks analysed from the original, so a version-N row made by the backfill and one made on upload are not identical for the same audio; tracks uploaded between the backfill and the switch need a second backfill run.
- A failed track stays failed until its failure row is deleted.

## Alternatives considered

- Keep the unique index on `track_id` and add a second table per version: breaks the one-table-per-model-family rule (D-014) and the readers' single table name.
- Re-analyse from originals: they are deleted after 7 days.
- A cursor in the job payload: needs state to be kept; the data already says what is left.
- Admin command-line trigger only: the API is behind the same role as moderation and the owner can use it from the web later.
