# Analyzer versions, backfills and new embedding dimensions

How a new analyzer version, or an embedding of another size, goes live without downtime (#13, D-059, D-014).

## Rules

- Every analysis row and embedding row carries the `model_version` of the analyzer that wrote it. Rows of different versions coexist: `track_analysis` is unique per (track, analyzer, version), `track_embeddings_discogs_effnet` is keyed by (track, version) since migration 0009.
- Readers show one version, the active one (`ACTIVE_ANALYZER_VERSION`). They all build their SQL from `watify.analysis.reads`: `ANALYSIS_LATERAL` (the join to the analysis row of the bound `:model_version`), `analysis_for_tracks`, `EMBEDDING_TABLE`. Search, browse, More like this and For you use them; a new reader must too, and never names a version or table itself.
- Changing what readers show is one environment variable. Nothing is deleted when it moves, so moving it back is the rollback.

## Switching to a new analyzer version

1. Add the analyzer and register it in `watify.analysis.registry.ANALYZERS` under its `model_version` (for example `"2"`). Deploy. Reads still show the old version.
2. Start the backfill as an admin: `POST /admin/analysis/backfill` with `{"version": "2", "batch_size": 50}`. The job `analysis.backfill` analyses tracks that have a stream and no row of that version, from `stream.m4a` (originals are gone after 7 days, D-016), `batch_size` at a time, then queues itself again until none remain. Repeat the call to resume after a stop; finished tracks are skipped. The answer's `remaining` says how many are left; a track that failed has a `track_analysis_failures` row of that version (delete it to try again).
3. When `remaining` is 0, set `ACTIVE_ANALYZER_VERSION=2` and deploy. The API and worker now read and write version 2. Browse, search filters and the genre tree switch with it.
4. Run `search.reindex_all_tracks` (the search document holds the effective genre and style) and let `recs.nightly` recompute taste vectors, or enqueue `recs.refresh_taste` for active users. `user_taste` is keyed by version, so a missing v2 taste just falls back to the shelves that need none.
5. Keep version 1 rows for a release; delete them in a later migration (contract) once nobody needs the rollback.

New uploads are analysed with the active analyzer. Between steps 1 and 3 they have no row of the new version; run the backfill again after step 3's deploy, or just before it, to catch them.

## A new embedding dimension

The Discogs-EffNet table is `halfvec(1280)`. A model with another size cannot share it, because a column has one dimension and an HNSW index covers one column. Expand, backfill, switch, contract:

1. **Expand** (migration, safe beside the running release). One table per model family, with its own HNSW index. Template, for a model `foo` of 768 dimensions:

   ```python
   def upgrade() -> None:
       op.execute(
           """
           CREATE TABLE track_embeddings_foo (
               track_id uuid NOT NULL REFERENCES tracks (id) ON DELETE CASCADE,
               model_version text NOT NULL,
               embedding halfvec(768) NOT NULL,
               created_at timestamptz NOT NULL DEFAULT now(),
               PRIMARY KEY (track_id, model_version)
           )
           """
       )
       op.execute(
           "CREATE INDEX track_embeddings_foo_embedding_idx "
           "ON track_embeddings_foo USING hnsw (embedding halfvec_cosine_ops)"
       )
       # Taste vectors have the model's dimension too: a table beside user_taste.
       op.execute(
           """
           CREATE TABLE user_taste_foo (
               user_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
               model_version text NOT NULL,
               taste halfvec(768) NOT NULL,
               updated_at timestamptz NOT NULL DEFAULT now(),
               PRIMARY KEY (user_id, model_version)
           )
           """
       )
   ```

   `downgrade` drops both. Add the tables to `docs/architecture/data-model.md` (the schema test compares its columns).
2. **Code.** Add the table to `watify.tracks.analyze.EMBEDDING_UPSERTS` under the analyzer's `model_id`, and make `watify.analysis.reads` (`EMBEDDING_TABLE`, `HNSW_INDEX`) and the taste table follow the active version's family. The families then differ by version only through these names; the queries stay the same.
3. **Backfill** the new analyzer version as above. The old table keeps serving reads meanwhile.
4. **Switch** `ACTIVE_ANALYZER_VERSION`, reindex, refresh taste vectors.
5. **Contract**, one release later: drop the old table and its index in a migration.

Building an HNSW index on a filled table takes time and memory; the expand migration creates the index on an empty table and the backfill fills it, so the migration stays instant. Size `maintenance_work_mem` for the first fill on the production database before a large backfill (at under 1,000 users and a few thousand tracks this is seconds).
