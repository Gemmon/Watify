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

`python -m watify.seed --tracks 10000` (and the benchmark) insert deterministic bulk rows: 200 uploaders with two-word names, titles from word lists, one to three tags, 8 genres with 3 to 6 styles each, BPM 60 to 180, a key and scale, a heavy-tailed play count, an analysis row of the active analyzer version and a search document made by `refresh_search_document`. The same number always gives the same row, so a run extends a smaller one and reruns change nothing.

## Benchmark

`backend/tests/integration/test_search_benchmark.py` (runs with the other integration tests in CI, and locally against any Postgres in `TEST_DATABASE_URL`): migrate a scratch database, seed 10,000 tracks, run `ANALYZE` (what autovacuum does in production), then time `GET /search` through the real app, 40 requests per scenario after a warm-up pass, with page size 20. Each request is the whole endpoint: candidates, filters, ordering, the page of tracks with their analysis and media lookups, and the users section. The test fails if any scenario's p95 or the p95 of all requests is 200 ms or more, and prints the table and an `EXPLAIN (ANALYZE, BUFFERS)` of the tracks query per scenario into the CI log (the job summary of the backend job has the same text).

BENCHMARK_RESULTS_PLACEHOLDER
