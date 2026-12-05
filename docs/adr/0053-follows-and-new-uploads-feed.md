# D-053. Follows and the new-uploads feed

- Status: proposed
- Date: 2026-12-05
- Decided by: worker's proposal (#20), waiting for the user's review
- Log: [decisions log](../decisions-log.md)

## Context

D-009 puts following users, with a feed of new uploads, in the MVP. The baseline schema already has `follows (follower_id, followee_id, created_at)` with a composite primary key, a no-self-follow check and an index on `followee_id`. D-043 gives `profile_visible`, `track_visible` and `not_blocked_with`, and `block_user` already deletes follows between two users in both directions.

## Decision

- **Endpoints.** `PUT` and `DELETE /users/{id}/follow` (204, idempotent, signed-in user, no accepted terms needed since nothing is published), `GET /users/{id}/followers`, `GET /users/{id}/following` (signed-out callers allowed) and `GET /me/feed`.
- **Rules.** Following yourself is 422. Following an unknown, banned, deleted or blocked (either way) user is 404, from `profile_visible`. Unfollowing never fails.
- **Lists.** Newest follow first, keyset on `(follows.created_at, other user id)`. Each listed user must pass `profile_visible` for the viewer, so blocked, banned and deleted users never appear even if a follow row survives. The list of a user the viewer may not see is 404. Items carry `id`, `display_name` and `followed_at`.
- **Feed.** Tracks with status `published` of followed users, `track_visible` for the caller, newest first by `(published_at, id)` keyset, using the owner and `(status, published_at, id)` indexes of the baseline. No new migration.
- **Not feed material.** Reposts, likes of followees and recommendations are not in the feed; it is only new uploads.

## Reason

The visibility conditions already encode every hiding rule, so the lists and the feed reuse them and stay correct if a follow outlives a block or a ban. Reusing the `likes` pattern (idempotent 204, `(timestamp, id)` keyset) keeps clients uniform. Fan-out on read is one indexed join, enough for under 1,000 users.

## Alternatives considered

- A precomputed per-user feed table (fan-out on write): extra writes and backfill for no gain at this size.
- Making the lists private to the owner: follower counts and graphs are public in most music apps, and blocking already hides the unwanted.
- 404 or 409 for following twice: breaks idempotent retries.
- Requiring accepted terms to follow: follows publish nothing, as D-042 decided for likes.
