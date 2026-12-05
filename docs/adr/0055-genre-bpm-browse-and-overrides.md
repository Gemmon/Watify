# D-055. Genre and BPM browse with uploader corrections

- Status: proposed
- Date: 2026-12-05
- Decided by: worker's proposal (#23), waiting for the user's review
- Log: [decisions log](../decisions-log.md)

## Context

Plan § 8 wants browsing by genre, style and BPM, and the uploader's correction of a wrong analysis (D-020: effective value is the override where set, else the active analysis). The baseline already has `track_overrides (track_id, genre, style, bpm)` and the SQL function `refresh_search_document`, and `watify.search.service` already computes the effective genre, style and BPM for search filters (D-049). The upload page (#32) waits for an API to double or halve a BPM and to correct genre and BPM.

## Decision

- **No migration.** `track_overrides` is used as it is; the analysis rows are never touched, so the pair (analysis, override) stays as labelled data.
- **Corrections.** `PUT /tracks/{id}/overrides` (owner only, accepted terms, 404 for others) takes `genre`, `style`, `bpm` and `bpm_action` (`double` or `half`). A field sent replaces the stored value and `null` clears it; a field left out stays. `bpm_action` starts from the effective BPM and is 422 without one, when sent with `bpm`, or when the result leaves 1 to 400. `genre` must be one of the 15 top-level genres (any case, stored in taxonomy spelling); `style` is free text of up to 60 characters, since the Discogs style labels live in the model and not in our code. BPM is rounded to one decimal. `DELETE /tracks/{id}/overrides` removes the row. Every write refreshes the search document in the same transaction.
- **Track JSON** gains `overrides` (the stored corrections or null) and `effective` (genre, style, BPM: override, else analysis), so clients never recompute the rule.
- **Browse.** `GET /genres` lists all 15 top-level genres in taxonomy order with a count and the styles that have tracks, counted by effective values over published public tracks of active owners. It is the same for every viewer, so it is cached in the API process for 60 seconds and cleared at once by a correction made in that process. `GET /tracks` filters by exact genre and style and an inclusive BPM range, sorted `new` or `popular`, with the keyset pages of search; it runs the search query without a text query. `GET /bpm-buckets` counts the buckets under 80, 80-99, 100-119, 120-139, 140-159 and 160+ (bounds 79.9, 99.9, ... as BPM has one decimal), optionally within a genre and style, for the caller's visibility. The octave flag is shown by clients as the half and double values next to the stored one; the buckets count the stored BPM.
- **One rule.** Genre counts, bucket counts and the list reuse the effective-value SQL of search (`_GENRE`, `_STYLE`, `_BPM`, joins), not a copy.

## Reason

The table, the search document function and the effective-value SQL exist, so this adds endpoints and no schema. Merge semantics let the double and half buttons send one field without resending the form. A canonical genre list keeps the tree at 15 entries and the counts honest. A per-process cache is enough for the cheap but global tree at under 1,000 users and needs no cache service.

## Alternatives considered

- A migration with an `octave_flag` or a `labelled_at` column on the override: nothing reads it yet, and the row's timestamps already say when.
- Whole-object `PUT` replacement: the double and half buttons would have to resend genre and style.
- Free-text genres: the tree would grow unbounded entries and strange spellings.
- A materialized view for the tree: one grouped query over indexed data is quick, and a view needs refresh jobs.
- Viewer-specific counts in the tree: blocks would make it uncacheable for a count that is only a guide.
