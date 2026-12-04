# D-042. Likes and listen events

- Status: accepted
- Date: 2026-12-04
- Decided by: user at review (2026-12-04), on the worker's proposal
- Log: [decisions log](../decisions-log.md)

## Context

#18 adds likes and listen events (plan.md § 7); listen events feed play counts and the taste vector (plan.md § 9, D-021). The tables exist since migration 0001 (D-033). The issue fixes the event shape: `client_event_id`, track, `start` or `end`, on `end` `listened_ms` and `reason`, `position_ms`, `source`, `occurred_at`, and no play id.

## Decision

- Likes: `PUT` and `DELETE /tracks/{id}/like` are idempotent (204). `PUT` answers 404 for a track the caller may not see (`watify.visibility`); `DELETE` always works. `GET /me/likes` pages (keyset on `created_at`, `track_id`) through the liked tracks the caller may still see, as full track objects with `liked_at`. A like needs a signed-in user, not accepted terms: it publishes nothing (D-029).
- `POST /listens` takes 1 to 100 events. `end` needs `listened_ms` (0 to 24 h) and `reason` (`complete`, `skip`, `stop`, `close`); `start` carries neither. `source` is `search`, `playlist`, `feed`, `track` or `recs:<shelf>` for the four shelves. Each event is inserted with `ON CONFLICT (user_id, client_event_id) DO NOTHING`, so a resent batch counts once. An event for a track the caller may not see is skipped, not an error, so one hidden track does not fail an offline client's whole resend. The answer is `{accepted, duplicates, ignored}`.
- Migration 0005 (expand only) adds `listen_events.reason` with a check constraint.
- Pairing: with no play id, an `end` belongs to the user's latest earlier `start` of that track. A `start` is open when the user has no `end` for that track at or after it.
- Nightly job `listens.nightly` (in `PERIODIC_JOBS`): (1) closes starts received 24 hours ago or more that are still open, with an `end` of reason `close`, 0 ms listened and an id derived from the start's, so a rerun adds nothing; (2) rolls events with `occurred_at` older than 180 days into `listen_daily` and deletes them, 10,000 at a time, each batch one SQL statement (delete returning, insert on conflict add), so an event is in exactly one table; (3) recomputes `track_stats`: `play_count` = raw `end` events of 30 s or more plus the sum of `listen_daily.plays`, `like_count` = likes.

## Reason

The issue's event shape has no play id, and adding one would change a shape the clients are built to. Pairing by user and track is exact for one player; for two overlapping plays of one track it can mis-pair, which costs at most one miscounted close and never counts a play that was under 30 s. One statement for the roll-up keeps it crash-safe and idempotent without a lock. Recomputing the stats instead of adding deltas cannot drift, and at under 1,000 users the full aggregate is cheap.

## Alternatives considered

- A client `play_id` on both events: cleaner pairing, one more field every client must send.
- Reject the whole batch when one track is hidden: an offline client would resend the same failing batch forever.
- Stats by deltas on every event: drifts when events repeat or roll up; a periodic recompute is simpler to trust.

## Consequences

- A like or a listen is visible in `track_stats` only after the next nightly run.
- #31 (web player) generates one UUID per event, retries a failed batch unchanged, and sends `start` then `end` for each play.
- #22 and #25 read `listen_events` for recent behaviour and `listen_daily` for older behaviour.

## Sources

- [D-021](0021-recommendations-content-first.md), [D-033](0033-schema-conventions.md), [D-029](0029-moderation-baseline.md)
