# Search

How `GET /search` finds, ranks and filters tracks, and what it costs (#22, D-020, [D-049](../adr/0049-search-endpoint-ranking-and-filters.md)). The tables and the search document are in the [data model](data-model.md#search); the endpoint is in the [API overview](../api/overview.md#browse-and-search). Code: `backend/src/watify/search/service.py` and `backend/src/watify/api/routers/search.py`.

## Request

`GET /search?q&genre&style&bpm_min&bpm_max&key&sort&cursor&limit`

- `q` (at most 200 characters) is optional. Without it the tracks are the filtered list, newest first; `sort=relevance` then means `new`.
- `genre`, `style`: case-insensitive equality on the effective value (never a substring: `Electro` does not find `Electronic`).
- `bpm_min`, `bpm_max`: inclusive, 1 to 400, on the effective BPM; tracks with no BPM never match a BPM filter. `bpm_min > bpm_max` is a 422.
- `key`: `A`, `C#`, `Bb`, optionally with a scale (`A minor`). It matches the analysis (there is no key override), and a sharp also matches its flat (`C#` finds `Db`).
- `sort`: `relevance` (default), `new` (`published_at`), `popular` (`track_stats.play_count`, plays of 30 s or more). Every order ends on the track id, so the keyset cursor is total; the cursor holds the sort key and the id and is only valid for the sort it came from (a mismatch is a 400).
- Answer: `{tracks: {items, next_cursor}, users: [{id, display_name}]}`. Items are the same `Track` objects as `GET /tracks/{id}`. `users` holds at most 5 users, only on the first page of a search with `q`.

Effective value: per field, the uploader's `track_overrides` row where it sets the field, else the newest `track_analysis` row of the active analyzer version (`ACTIVE_ANALYZER_VERSION`), the same rule as the search document.

Who is returned: only `published` and `public` tracks, for every caller (the owner included), and only those `track_visible` lets the caller see: no block either way, owner active. Removed, held, rejected, draft and private tracks never appear. Users go through `profile_visible`, so blocked and banned users are hidden.

## Query shape

A track is a candidate when any of three conditions holds; each runs on its own GIN index and the id sets are unioned, so a track found twice appears once:

1. `search_document @@ websearch_to_tsquery('simple', immutable_unaccent(:q))` (`tracks_search_document_idx`): title, artist, tags, effective genre and style, whole words.
2. `immutable_unaccent(:q) <% immutable_unaccent(title)` (`tracks_title_unaccent_trgm_idx`): typos in the title.
3. `owner_id IN (users with immutable_unaccent(:q) <% immutable_unaccent(display_name))` (`users_display_name_unaccent_trgm_idx`): typos in the artist.

Then, on the candidates only: join the owner, the override, the newest analysis of the active version and the play count; apply the published, public, `track_visible` and filter conditions; order; keyset condition; `LIMIT page + 1`.

Relevance, a `float8` computed per candidate:

    1 when the words match (else 0)
    + ts_rank(search_document, query, 32)           -- 0 to 1, by weight A title, B artist, C tags and genre
    + 0.5 * greatest(word_similarity(q, title), word_similarity(q, artist))

So every exact word match outranks every typo-only match; within a group `ts_rank` and similarity order the results.

### The typo threshold

`<%` is true when `word_similarity` reaches `pg_trgm.word_similarity_threshold`, default 0.6. A swapped pair of letters is the hardest common typo for trigrams: `tehcno` and `techno` share 3 of 11 trigrams (0.27), so the request sets the threshold to 0.25 with `set_config('pg_trgm.word_similarity_threshold', '0.25', true)`. The `true` makes it local to the transaction, so it cannot stay on a pooled connection (Neon's pooler, SQLAlchemy's pool). A lower threshold finds more typos and also more near-misses; ranking keeps the near-misses below, and the benchmark below measures the cost.

### Why unaccented trigram indexes

Migration 0006 indexes `immutable_unaccent(title)` and `immutable_unaccent(display_name)`, the same normalisation as the tsvector, so `bjork` finds `Björk` and `cafe` finds `Café`. The plain 0001 trigram indexes stay until a later contract step.

## Seeded data

`python -m watify.seed --tracks 10000` (and the benchmark) insert deterministic bulk rows: 200 uploaders with two-word names, each owning blocks of 20 consecutive tracks (D-050, for more like this), titles from word lists, one to three tags, 8 genres with 3 to 6 styles each, BPM 60 to 180, a key and scale, a heavy-tailed play count, an analysis row of the active analyzer version and a search document made by `refresh_search_document`. The same number always gives the same row, so a run extends a smaller one and reruns change nothing.

## Benchmark

`backend/tests/integration/test_search_benchmark.py` (pytest marker `benchmark`; CI runs it in the backend job's "Benchmarks" step only when search, recs, the seed or the benchmark tests change, and on main, D-057; locally it runs with the other integration tests against any Postgres in `TEST_DATABASE_URL`): migrate a scratch database, seed 10,000 tracks, run `ANALYZE` (what autovacuum does in production), then time `GET /search` through the real app, 40 requests per scenario after a warm-up pass, with page size 20. Each request is the whole endpoint: candidates, filters, ordering, the page of tracks with their analysis and media lookups, and the users section. The test fails if any scenario's p95 or the p95 of all requests is 200 ms or more, and prints the table and an `EXPLAIN (ANALYZE, BUFFERS)` of the tracks query per scenario into the CI log (the job summary of the backend job has the same text).

### Results

GitHub Actions run [47372742845](https://github.com/Gemmon/Watify/actions/runs/47372742845) (`ubuntu-24.04`, `pgvector/pgvector:pg18` service container, 2026-12-04): 10,005 tracks (the 10,000 bulk rows and the 5 base seed rows; 205 users), seeded in 2.3 s. Each scenario cycles through the variants in `SCENARIOS` (for example `midnight`, `velvet dreams`, `neon highway`, `silent echoes` for words in a title). Every request returned a full page of 20 tracks.

| Scenario | p50 ms | p95 ms | max ms |
|---|---|---|---|
| words in a title | 54.4 | 75.1 | 86.2 |
| a common word (`dreams`, `fire`) | 35.6 | 38.1 | 43.4 |
| artist name | 47.3 | 55.9 | 70.3 |
| tag | 43.2 | 51.3 | 52.4 |
| genre and style words | 32.2 | 34.4 | 35.3 |
| typo in a title | 38.1 | 48.4 | 56.3 |
| typo in an artist | 46.7 | 49.4 | 51.8 |
| typo, swapped letters (`tehcno`) | 27.8 | 29.5 | 34.5 |
| filters only | 69.1 | 76.2 | 98.9 |
| words with filters | 39.2 | 101.8 | 105.3 |
| typo with filters | 33.1 | 39.1 | 53.3 |
| no query, newest | 23.4 | 23.6 | 30.5 |
| second page | 37.2 | 40.1 | 60.3 |
| **all 520 requests** | **37.1** | **73.0** | **105.3** |

The p95 of all requests is 73 ms against the 200 ms budget; the worst scenario p95 is 102 ms. These are whole-request times through `TestClient` on a shared runner, so they include FastAPI, the page's per-track analysis and media lookups (two small queries per item) and the users section; the SQL of the tracks query is 1 to 25 ms of that (below). Measure again on Neon before relying on the number there: a network hop per query matters, and a page costs about 40 queries.

### `EXPLAIN (ANALYZE, BUFFERS)` notes

The full plans for eleven inputs are in the backend job log of the run above (step "Integration tests", and its summary). What they show on 10,005 tracks, after `ANALYZE`:

| Input | Tracks query | Plan |
|---|---|---|
| `midnight` (588 candidates) | 11.0 ms | `tracks_search_document_idx` and `tracks_title_unaccent_trgm_idx` bitmap scans, `Unique` over the union, 588 primary-key lookups, top-N heapsort of 21 rows. The artist branch seq-scans `users` (205 rows) and finds nothing, so its `tracks_owner_id_idx` scan never runs. |
| `dreams` (557) | 9.9 ms | Same shape. |
| `lofi` (a tag, 1,248 candidates) | 16.0 ms | Only the document branch finds rows; time grows with the candidate count, because every candidate is scored. |
| `nova collective` (an artist) | 23.4 ms | 29 users match, so the planner picks a seq scan of `tracks` (10,005 rows) hashed against them instead of an owner-index scan; 1,423 candidates. |
| `midngiht` (typo, title) | 10.4 ms | The title trigram index finds the 588 `midnight` titles; the document branch is empty. |
| `nova colective` (typo, artist) | 22.3 ms | Same as `nova collective`. |
| `tehcno` (swapped letters) | 1.5 ms | The title trigram index finds `Seed Techno 128`; the artist branch also admits one artist whose name is 0.25 similar, with 54 tracks, which rank below. |
| genre, style and BPM range, no query | 67 ms (52 ms in the plan's top node; 12 ms of it is JIT) | Seq scan of all 10,005 tracks, a lookup of each track's analysis, then the filters. No index covers the effective value, because it is a `coalesce` over two tables. |
| `dreams` with genre and BPM | 6.2 ms | The candidate set is small, so the filters cost almost nothing. |
| `midngiht` with genre and BPM | 7.1 ms | Same. |
| no query, newest | 0.17 ms | `tracks_status_published_at_id_idx` index scan stopping after 21 rows. |

Reading them:

- Anything with `q` is bounded by its candidate count (up to about 1,250 here), roughly 10 ms per 600 candidates. A query that matches a large share of the catalogue (a one-letter query, a word in half the titles) scores that share; at 10,000 tracks that is still far under budget.
- The filter-only list is the one query whose cost grows with the whole catalogue (about 4 to 5 ms per 1,000 tracks plus JIT). It is fine at the MVP's 10,000 tracks (D-001) and about 10 times over budget at 100,000. When that matters, copy the effective genre, style and BPM onto `tracks` (maintained where `refresh_search_document` runs) and index them; that is a migration and a change to the write paths, not to the API.
- The artist typo branch can seq-scan `tracks`; at 10,000 rows that is 0.5 ms. It stays on `tracks_owner_id_idx` when few users match.
- The plans are the custom plans `EXPLAIN` makes. The API's driver prepares a statement after five uses and may switch to a generic plan; the benchmark's 40 requests per scenario cross that point, so the table above includes it.

Run it again with `uv run pytest tests/integration/test_search_benchmark.py -s` (needs `TEST_DATABASE_URL`); `-s` shows the report that CI shows in its log.
