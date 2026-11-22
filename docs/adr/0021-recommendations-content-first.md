# D-021. Recommendations: content embeddings first, collaborative filtering later

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

The user wants recommendations based on taste and similar previous listens. With under 1k users, listen data is too sparse for collaborative filtering at launch.

## Decision

MVP: (1) 'More like this' = pgvector nearest neighbours on the active embedding model, filtered (published, not blocked) and diversified (MMR). (2) 'For you' = a per-user taste vector, the recency-weighted mean of embeddings of liked (weight 3) and completed (1) tracks minus skipped (-0.5), refreshed by a job; candidates from nearest neighbours of the taste vector, new uploads of followed users and popular tracks in the user's onboarding genres; recently played tracks excluded. (3) 'Because you listened to X' shelves from recent completions. Listen events (start, progress, end, skip, completion %, source) and recommendation impressions and clicks are logged from day one. Add implicit ALS (`implicit`, MIT) as a hybrid signal once there are about 50k listen events.

## Reason

Content embeddings solve cold start for new tracks immediately and need no user data; the taste vector directly implements 'similar to previous listens'; logging now makes the later collaborative model and offline evaluation possible.

## Alternatives considered

- Collaborative filtering from day one (cold start, sparse data)
- Popularity only

## Consequences

- An offline evaluation script (hit-rate@10 on held-out listens) guards changes.
- Recommendations depend on the active embedding model; a model swap (D-005) requires a backfill before switching.

## Sources

- [results/stack-researcher.md](../../results/stack-researcher.md)
- [results/audio-ml-researcher.md](../../results/audio-ml-researcher.md)
- <https://github.com/benfred/implicit>
