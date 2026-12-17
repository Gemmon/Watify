# D-084. Public like and play counts on tracks

- Status: accepted
- Date: 2026-12-16
- Decided by: the owner (scope on 2026-12-16; implementation, including the one site-wide
  lock, approved on 2026-12-17)
- Amends: [D-042](0042-likes-and-listen-events.md)
- Log: [decisions log](../decisions-log.md)

## Decision

Every `Track` response includes `stats` with `likes`, `plays` and `updated_at`. Everyone
who can see the track sees the same counts. Blocks and bans leave counts as they were.
Account erasure removes the account's likes and lowers the counts in the same transaction.

A successful insert or delete of a like updates its count in that transaction. The nightly
job recounts both likes and plays and records its play recount time. The API returns zero
counts for a missing stats row and a null timestamp until the first recorded recount.
The web displays full counts on the track page, compact counts in rows, and the play
counting cadence through a disclosure on the track page.

## Reason

Likes provide immediate feedback. Plays come from the existing nightly job and can lag by
a day. A separate nullable recount timestamp keeps the play count's age accurate after a
like or account erasure. Batching track details keeps the SQL statement count independent of
the page size.

## Consequences

Like changes, the database phase of account erasure and the recount share a transaction
advisory lock. They take it before row locks. The recount counts plays first, without the
lock (likes never touch the listen tables), then takes the lock and snapshots the likes in
a separate statement, so likes wait only for that short part. Writers pin track parents before changing their
likes or stats. A hard track deletion cascades both and can proceed once the pins clear.
Account erasure and draft discard acquire the user row before owned track rows; erasure
takes it FOR UPDATE, so a discard that already holds the user waits instead of deadlocking.
The advisory lock can briefly queue writes across different tracks. The MVP's traffic and
daily recount cadence fit this trade-off.

Migration 0016 expands the schema with `plays_counted_at`. Existing timestamps cannot
establish when plays were last counted, so the first recount populates the new field.
0016 follows 0015 (#116, user management), so the history keeps one head. The web and
Kotlin clients are regenerated from OpenAPI.

## Sources

- [Issue #121](https://github.com/Gemmon/Watify/issues/121) and the scope agreed with the owner on 2026-12-16.
