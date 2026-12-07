# D-050. More like this: filtered HNSW kNN with iterative scans, MMR in Python, uploader cap

- Status: accepted
- Date: 2026-12-04
- Decided by: user at review (2026-12-04), on the worker's proposal
- Log: [decisions log](../decisions-log.md)

## Context

#24 builds `GET /tracks/{id}/similar` (D-021): the nearest neighbours of a track's embedding on the active analyzer version, never unpublished, private, removed or blocked content or the caller's own tracks, re-ranked with MMR, at most two tracks per uploader in the top 10, p95 under 100 ms on 10,000 tracks (NFR-002). Embeddings are `halfvec(1280)` in `track_embeddings_discogs_effnet` with one HNSW index (`halfvec_cosine_ops`, D-014).

An HNSW scan returns at most `hnsw.ef_search` rows (40 by default). When filters are applied after the scan, rows they drop are simply missing: a track whose neighbourhood is full of the caller's own or hidden tracks gets a short or empty answer. pgvector 0.8 added iterative index scans (`hnsw.iterative_scan`), which keep the scan going until enough rows pass the filters (up to `hnsw.max_scan_tuples`, 20,000 by default). CI's `pgvector/pgvector:pg18` image ships pgvector 0.8 (the benchmark prints the exact version), and Neon lists pgvector 0.8.7 for Postgres 14 to 18.

The seed (#7, extended by #22 and D-049) had no embeddings, and its 200 bulk uploaders were drawn at random per track, so no uploader's tracks sat together and neither MMR nor the uploader cap could be tested on it.

## Decision

- **Query.** One SQL statement: the track's embedding of the active version is read once (a materialized CTE), then `ORDER BY embedding <=> query LIMIT SIMILAR_CANDIDATES` over the embedding table joined to `tracks`, with every filter inside the same statement: the active `model_version`, not the track itself, `owner_id IS DISTINCT FROM` the caller, and `track_visible` (`watify.visibility`). Before it, in the request's transaction, `set_config(..., true)` (SET LOCAL) sets `hnsw.ef_search = SIMILAR_EF_SEARCH`, `hnsw.iterative_scan = relaxed_order` and `plan_cache_mode = force_custom_plan` (psycopg prepares a statement on its sixth run, and a generic plan Postgres then caches keeps the settings it was built under: in CI one built for the exact ground truth, with `enable_indexscan = off`, went on scanning every row for the index queries); the rows are re-sorted by distance in Python, since relaxed order may return them slightly out of order. A test checks with `EXPLAIN` that the plan drives the scan from the HNSW index. pgvector 0.8 or newer is required.
- **Defaults.** `SIMILAR_CANDIDATES = 100` (over-fetch for MMR and the cap), `SIMILAR_EF_SEARCH = 100`, `SIMILAR_MMR_LAMBDA = 0.7`; all three are environment settings.
- **Re-ranking.** The candidates' vectors come back in binary (`halfvec_send`, 2 bytes a dimension); numpy computes their pairwise cosine similarities, and `watify.domain.similar.mmr_rerank` (pure Python, unit-tested) picks the answer: `lambda * similarity to the track - (1 - lambda) * max similarity to what is already picked`, skipping any candidate whose uploader already has 2 picks. The cap holds over the whole answer (`limit` 1 to 20, default 10); when candidates run out the answer is shorter rather than breaking the cap. MMR is greedy, so on near-tied candidates one different candidate can change several later picks: an answer over HNSW's candidates need not equal MMR over the exact neighbours, and the tests check the answer against MMR over the same candidates and the candidates against a sequential scan, separately.
- **Answer.** `{items: [{track, similarity}]}`, most similar first; 404 when the caller may not see the track (signed-out callers allowed, as for `GET /tracks/{id}`); an empty list while the track has no embedding of the active version.
- **Seed.** Bulk track n belongs to D-049's bulk user `((n - 1) // 20) % 200`, so uploaders own blocks of 20 consecutive tracks (about 50 tracks each at 10,000); titles, tags and analyses per track are unchanged, as are the 200 named users search matches. Every seeded track gets a synthetic 1280-d embedding generated in Postgres: cluster centre + 0.5 × block offset + 0.5 × noise. The 20 tracks of a block share a cluster and an offset; there are 23 clusters, prime to the 200 uploaders, so one uploader's blocks land in different clusters and a cluster of about 435 tracks holds blocks of about 20 uploaders. (With one cluster and offset per uploader, a track's 100 candidates were mostly its own uploader's ~50 tracks, and the rest came from two or three uploaders, so the cap left fewer than 10.) The named tracks are clustered by genre. Embeddings are written under the same `model_version` as the seed's analysis rows (the active analyzer version), so the API reads them without extra configuration. Centres and offsets are a hash of their numbers, so reruns agree. The embeddings do not follow the random genres of the analyses; they exist to give kNN, MMR and the cap real structure, not to match the labels.
- **Benchmark.** `tests/integration/test_similar.py` seeds 10,000 tracks in a scratch database in CI and measures kNN recall against a sequential scan and latency for several `hnsw.ef_search` values, and the endpoint's p95, which must stay under 100 ms; it prints the table and writes it to the job summary. The numbers of the first run are in [docs/testing/strategy.md](../testing/strategy.md#more-like-this-first-measurement-24-d-050): recall@10 and recall@100 of 1.000 from `ef_search` 64 up, kNN p95 7.1 ms at 100, endpoint p95 36.2 ms.

## Reason

Filters inside the scan plus iterative scans make starvation impossible up to 20,000 scanned rows, which is twice the MVP catalogue, without a retry loop or a guessed over-fetch factor; `relaxed_order` gives better recall than `strict_order` and the re-sort restores the order. One statement keeps the request at one round trip for the neighbours. Pairwise similarities of 100 vectors are one small matrix product in numpy (already a dependency), while computing 10,000 pairs in SQL or parsing text vectors costs several milliseconds; keeping the MMR rule in `watify.domain` keeps it testable without a database. Clustered synthetic embeddings with uploaders that sit together make the cap and MMR do real work in tests: without the cap, every top 10 of the seed would hold more than two tracks of one uploader.

## Alternatives considered

- kNN in a CTE without filters, filtering afterwards with a retry at a larger over-fetch: two to three round trips in the bad case and still bounded by `ef_search` without iterative scans.
- Exact search (sequential scan): fast enough at 10,000 tracks, but grows linearly and gives up the index D-014 chose.
- `hnsw.iterative_scan = strict_order`: exact order, lower recall in pgvector's own guidance.
- Pairwise similarities in SQL (`a.embedding <=> b.embedding` for every pair): no vector transfer, but 10,000 distance computations and rows per request.
- Relaxing the uploader cap when too few candidates remain: breaks the rule the issue's Done when states.
- Embeddings generated in Python and sent as text: about 90 MB of SQL for 10,000 tracks.

## Consequences

- Postgres must have pgvector 0.8 or newer; on an older one `set_config('hnsw.iterative_scan', ...)` is ignored or refused, and filters can starve answers again.
- A catalogue past about 20,000 embeddings needs `hnsw.max_scan_tuples` reviewed, or a caller with a flood of own tracks near a seed could again see short answers.
- Impressions of the shelf (`rec_impressions`, `more_like_this`) are logged with the other shelves in #25.
- Seeded embeddings carry the active analyzer version the seed ran with; after `ACTIVE_ANALYZER_VERSION` changes, reseed or the shelf is empty on seed data.

## Sources

- pgvector README, "Iterative Index Scans" and "Filtering": https://github.com/pgvector/pgvector
- Neon, Postgres extensions: https://neon.com/docs/extensions/pg-extensions
- Carbonell and Goldstein (1998), "The use of MMR, diversity-based reranking for reordering documents and producing summaries", SIGIR.
