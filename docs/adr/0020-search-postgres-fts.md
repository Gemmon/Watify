# D-020. Search: PostgreSQL full-text search with trigram fuzziness

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

Search must cover titles, artist names, tags and genres, tolerate typos, and filter by genre and BPM range, for under 10k tracks.

## Decision

A `search_document` tsvector column on `tracks` (config `simple` with unaccent) over title, uploader display name, tags and effective genre and style labels, maintained by one database function that the write paths call (track edits, analysis, overrides) plus a reindex job after display-name changes and analyzer switches (a GENERATED column cannot read other tables); ranked with ts_rank, unioned with pg_trgm similarity matches for typos; filters for genre, style, BPM range and key; keyset pagination. Meilisearch (MIT core) is added only when typo tolerance or facet speed becomes a measured problem.

## Reason

No extra service on the free tier; good enough for tens of thousands of tracks; filters are plain SQL next to the data.

## Alternatives considered

- Meilisearch (one more service)
- Typesense (GPL-3.0 server)
- ParadeDB (AGPL, extension may not be allowed on Neon)
- OpenSearch

## Consequences

- Search quality is tested with a typo and filter suite on seed data, with a p95 latency budget.
- Wording aligned on 2026-11-22 after the docs-writer review (results/docs-writer.md, Disagreements and gaps).

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
