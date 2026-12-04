# D-049. Search endpoint: candidate union, tiered relevance, effective-value filters and transaction-local typo threshold

- Status: proposed
- Date: 2026-12-04
- Decided by: worker for #22 (proposal, waiting for the user's review)
- Log: [decisions log](../decisions-log.md)

## Context

D-020 fixed the search design: a `search_document` tsvector ranked with `ts_rank`, unioned with `pg_trgm` similarity matches for typos, filters for genre, style, BPM and key, keyset pagination. #22 builds `GET /search` on it and left open how the union is written, how the two scores merge, how loose the typo match is, what "effective" genre and BPM mean for a filter, which tracks a search may return, and what the users section contains. pg_trgm's default word-similarity threshold is 0.6; a swapped pair of letters (`tehcno` for `techno`) shares 3 of 11 trigrams, so the default never finds it, and a threshold of 0.3 does not either.

## Decision

- **Endpoint.** `GET /search?q&genre&style&bpm_min&bpm_max&key&sort&cursor&limit` answers `{tracks: {items, next_cursor}, users: [...]}`. Signed-out callers may search; a bad token still answers 401. `q` is optional: without it the tracks are the filtered list, newest first (`relevance` falls back to `new`). `bpm_min > bpm_max` answers 422.
- **Candidates.** Three id sets are unioned (so a track found twice appears once): `search_document @@ websearch_to_tsquery('simple', immutable_unaccent(q))`; `immutable_unaccent(q) <% immutable_unaccent(title)`; and tracks whose owner satisfies `immutable_unaccent(q) <% immutable_unaccent(display_name)`. Each branch has its own GIN index. Visibility, filters, ordering and the page run on the union only.
- **Typo threshold.** `pg_trgm.word_similarity_threshold` is set to 0.25 with `set_config(..., is_local => true)` in the request's transaction, so no pooled connection keeps it. Ranking puts the closer matches first.
- **Relevance.** `1 (when the words match) + ts_rank(document, query, 32) + 0.5 * greatest(word similarity to the title, word similarity to the artist)`, so every exact word match ranks above every typo-only match. `new` is `published_at`, `popular` is `track_stats.play_count` (plays of 30 s or more, D-042); every order ends on the track id and the cursor holds the sort key and the id.
- **Filters.** On the effective value, per field: `track_overrides` where set, else the newest `track_analysis` row of the active analyzer version. `genre` and `style` are case-insensitive equality, never a substring; `bpm_min` and `bpm_max` are inclusive and exclude tracks with no BPM; `key` (`A`, `C#`, `Bb`, optionally `A minor`) matches the analysis only (the baseline has no key override) and a sharp also matches its flat.
- **Who is returned.** Only `published` and `public` tracks, for every caller including the owner, and only those `track_visible` allows (no block either way, owner active). Drafts, private, held, rejected and removed tracks are never listed; the owner finds them through their own track lists.
- **Users section.** Up to 5 users whose unaccented display name is word-similar to `q`, best first, through `profile_visible` (blocked and banned users are hidden). It comes with the first page of a search with `q` only.
- **Indexes (migration 0006).** GIN trigram indexes on `immutable_unaccent(tracks.title)` and `immutable_unaccent(users.display_name)`, so accents and typos use the same normalisation as the tsvector. The 0001 trigram indexes stay for now.
- **Seed and benchmark.** `watify.seed` bulk tracks become varied (titles, tags, 200 uploaders, genre, style, BPM, key, play counts), carry an analysis row of the active analyzer version and a search document. `tests/integration/test_search_benchmark.py` seeds 10,000 tracks, runs `ANALYZE`, times `GET /search` end to end and fails if any scenario or the whole run has a p95 of 200 ms or more; it prints `EXPLAIN (ANALYZE, BUFFERS)` into the CI log. Results are in [docs/architecture/search.md](../architecture/search.md).

## Reason

- The union of three index-backed branches keeps every branch on an index, which one `OR` across the tracks and users tables could not; the typo branches add only rows the tsvector missed.
- Tiering exact over typo matches keeps `techno` tracks above accidental near-misses of `tehcno`, while 0.25 is the loosest threshold that still finds a swapped pair of letters; the cost is more candidates for short queries, bounded by the ranking and the 10,000-track benchmark.
- A transaction-local setting cannot leak through a pooler (Neon) or a connection pool, and needs no change to the connection string.
- Filtering on the effective value is what the user sees on the track page (plan.md § 8); case-insensitive equality makes `electronic` and `Electronic` the same chip without becoming a prefix match that would turn `Electro` into `Electronic`.
- Excluding the owner's private and unpublished tracks keeps search a discovery surface with one visible rule, and guarantees that a removed track never appears, even to its owner.
- Seeding through the same SQL function the write paths use means the benchmark measures the real index shapes and the real document.

## Alternatives

- A default or fixed 0.3 trigram threshold: misses transposed letters.
- A vocabulary table of lexemes with trigram lookup and tsquery expansion: finds typos in tags and genres too, but needs maintenance on every write; reconsider if tag typos matter.
- `fuzzystrmatch` Levenshtein: one more extension, no index support, and a swapped pair costs 2.
- One query with `search_document @@ ... OR title % ...`: the planner cannot use both indexes across the join with `users`.
- Letting the owner search their own drafts and private tracks in the same endpoint: needs a second visibility rule; can be added as a filter later.
- Meilisearch (D-020): only when typo tolerance or facet speed becomes a measured problem; the benchmark is the measurement.
