# D-058. For you: taste refresh, blended shelves, impressions and an offline evaluation

- Status: proposed
- Date: 2026-12-07
- Decided by: worker's proposal (#25), waiting for the user's review
- Log: [decisions log](../decisions-log.md)

## Context

#25 builds the rest of D-021 on top of More like this (D-050): onboarding genres, a per-user taste vector, `GET /me/recommendations` with the shelves `for_you`, `because_you_listened` and `popular_in_genres`, impression and click logging, and `python -m watify.recs.evaluate`, an offline hit-rate@10 on held-out synthetic sessions that must beat a popularity baseline in CI. Its Done when: that evaluation beats the baseline, a new user with onboarding genres gets 20 recommendations, and impressions and clicks are logged.

The baseline schema already has `user_taste (user_id, model_version, taste halfvec(1280))`, `rec_impressions (user_id, shelf, position, track_id, shown_at)` with the four shelves in a check constraint, and `onboarding_genres (user_id, genre)`; listen events carry `source`, which D-042 already validates as `recs:<shelf>`. D-021 fixes the weights (like 3, complete 1, skip -0.5) and the candidate sources but not the recency weighting, the blend, when the refresh runs, or how a click is matched to an impression. The worker on Fly (D-047) starts on a wake and stops after 120 idle seconds, so waking it on every listen batch would keep it up for as long as anyone listens.

## Decision

- **No migration.** The baseline tables suffice.
- **Onboarding.** `PUT /me/onboarding-genres` replaces the caller's genres: at least 3 different of the 15 top-level genres (case-insensitive, stored in the taxonomy's spelling), else 422; `GET /me/onboarding-genres` reads them. Signed-in user, no terms needed (not publishing, as D-042 for likes).
- **Taste.** `refresh_taste(user)` reads likes, `end` events with reason `complete` or `skip`, and the `listen_daily` completions and skips; each signal's weight (3, 1, -0.5) is halved every 30 days of age (`TASTE_HALF_LIFE`), summed per track, and the 500 tracks with the largest |weight| that have an embedding of the active version give the taste: `sum(w * unit(embedding)) / sum(|w|)`, stored in `user_taste` as `halfvec`. No positive weight (only skips), or a zero result, deletes the row. The weighting is pure Python in `watify.domain.recs`; numpy does the mean.
- **When it runs.** `PUT/DELETE /tracks/{id}/like`, and `POST /listens` when the batch has a completed or skipped listen, enqueue `recs.refresh_taste` with the user id as idempotency key (one waiting job per user); they wake the worker only when the stored taste is missing or older than 15 minutes (`WAKE_AFTER`), otherwise the job waits for the next wake or cron. `recs.nightly` joins `queue.PERIODIC_JOBS` (cron every six hours, D-047): it recomputes every user with a signal or a stored taste (recency weights move with time) and deletes impressions older than 180 days, like the raw listens.
- **Exclusions.** Every shelf leaves out the caller's own tracks, tracks the caller may not see (`track_visible`: unpublished, private, removed, banned owner, blocks either way), tracks the caller played in the last 14 days (`RECENT_PLAYS`, any listen event) and tracks the caller liked. The filters sit inside each candidate query; in the kNN they are inside the HNSW scan with the iterative scan of D-050 (`knn_sql`, shared with More like this).
- **`for_you`.** Candidates: the kNN of the taste vector (`SIMILAR_CANDIDATES`, `SIMILAR_EF_SEARCH`), new uploads of followed users from the last 30 days (up to 50), and the 100 most played tracks in the onboarding genres by effective genre (D-055), overall when the user picked none. Each candidate gets one relevance, `similarity to the taste + 0.15 if followed + 0.1 * popularity`, with popularity `log(1 + plays)` scaled to 1 over the candidates; then D-050's MMR (`SIMILAR_MMR_LAMBDA`, vectors from the embeddings, none counts as 0 similarity) with at most 2 tracks per uploader. Without a taste vector (a new user) the followed and popular candidates alone fill the shelf. Each item says why it is there: `sources` of `taste`, `followed`, `popular`.
- **`because_you_listened`.** More like this around the caller's most recently completed track that has an embedding and is visible, with the exclusions; the answer names it in `because`. Empty until the caller completes a track.
- **`popular_in_genres`.** Most played first (then most liked, newest) in the onboarding genres, overall without any, at most 2 per uploader.
- **Answer.** `GET /me/recommendations?shelf=for_you|because_you_listened|popular_in_genres&limit=` (1 to 50, default 20, signed in): `{shelf, because, items: [{track, sources}]}`.
- **Impressions and clicks.** Every shelf served is one `rec_impressions` row per item (shelf, position from 0, track) in the same request; `GET /tracks/{id}/similar` logs `more_like_this` impressions when the caller is signed in. A click is not stored again: the client starts the track with listen `source` `recs:<shelf>` (D-042), and an impression counts as clicked when the same user starts that track from that shelf within 24 hours after it was shown, comparing server times (`shown_at`, `received_at`). `watify.recs.impressions.shelf_stats` computes impressions, users, clicked impressions and CTR per shelf; the evaluation command prints them for the last 30 days.
- **Offline evaluation.** `python -m watify.recs.evaluate [--users 200] [--seed 25]` runs on a seeded catalogue (`watify.seed --tracks 10000`) in one transaction that it rolls back. Each synthetic listener has 3 anchor tracks drawn at random; their 40 nearest neighbours are its favourites. A session is 30 distinct listens: 75 % from the favourites, completed; 25 % drawn by play count + 1, half of them skipped. The first 24 are stored as listen events of the last few days (so they are recent plays), `refresh_taste` runs, and the last 6 are held out; their completed tracks are the targets. For you's top 10 and the popularity baseline (the 10 most played tracks the listener has not played or liked) are scored by hit-rate@10 (share of listeners with a target in the top 10) and recall@10. The exit code is 1 when For you does not beat the baseline. `tests/integration/test_recs_evaluate.py` seeds 10,000 tracks in CI, runs the command, writes the report to the job summary, and checks that a new user with three onboarding genres gets 20 tracks in those genres logged as 20 impressions. The numbers of the first CI run are in [docs/testing/strategy.md](../testing/strategy.md#for-you-offline-evaluation-25-d-058).

## Reason

The tables and the source validation were built for this in the baseline, so only code is new. A 30-day half-life lets a listener's taste move within weeks while a year of history still counts a little; unit embeddings and the |weight| normaliser keep one loud track or a heavy listener from dominating. Coalescing jobs per user and waking only for a stale taste keep the taste fresh for a new listener (the first like or completion wakes the worker) without holding the worker up through a listening session; the six-hourly cron catches the rest. Putting exclusions inside the queries keeps one round trip per source and lets the iterative scan fill the answer. A single additive relevance with small, fixed bonuses lets taste lead, gives followed uploads a place even when they sound different, and lets the same MMR and cap as More like this diversify every source at once. Matching clicks through the listen `source` that D-042 already validates avoids a second write per play. The synthetic evaluation needs no real listeners, runs on the seed every CI run, and leaves nothing behind; it checks that the pipeline (taste, candidates, exclusions, blend, MMR) finds what a listener with a consistent taste would play next better than popularity does.

## Alternatives considered

- Refresh the taste inline in `GET /me/recommendations`: a few database round trips on every shelf view instead of one job per burst of events.
- Wake the worker on every listen batch: fresher tastes by minutes, but on Fly the worker would stay up during every listening session.
- No recency weighting, or a sliding 90-day window: old tastes would never fade, or would drop off a cliff.
- Ranking sources in fixed slots (for example 14 taste, 3 followed, 3 popular) instead of one relevance: simpler to explain, but a weak taste match would beat a strong followed upload and MMR could not compare across slots.
- A clicks table written by the client: a second request per play and a second source of truth next to the listen events.
- Evaluating on real held-out listens: the right measure later, but there are none yet; the command can grow a mode for it once there are.
- Implicit ALS as a candidate source now: D-021 waits for about 50,000 listen events.

## Consequences

- The synthetic sessions are drawn from the same embedding space the recommender searches, so the evaluation checks the pipeline and catches regressions; it does not prove the recommendations are good for real listeners. Re-evaluate on real listens once there are enough, before tuning the blend weights.
- Seed embeddings do not follow the seed's random genres (D-050), so on seed data a popular-in-genres track is not closer to a taste in that genre; the onboarding test only checks genres and counts.
- The popular candidates are a full scan of visible tracks sorted by play count (about 10,000 rows at MVP size) on every For you and popular shelf; a materialised top list per genre is the next step if it shows in the latency.
- A listener whose taste is fresh waits up to six hours for the next refresh unless something else wakes the worker; the first signal after 15 minutes wakes it again.
- Impressions are written on a GET, so a client that prefetches shelves inflates them; clients should fetch a shelf when it is shown.
- `rec_impressions` grows by about 20 rows per shelf view; the nightly job keeps 180 days.

## Sources

- Carbonell and Goldstein (1998), "The use of MMR, diversity-based reranking for reordering documents and producing summaries", SIGIR.
- pgvector README, "Iterative Index Scans": https://github.com/pgvector/pgvector
