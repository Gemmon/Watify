# D-069. Listening history from the listen events

- Status: accepted
- Date: 2026-12-16
- Decided by: the user, on the main agent's proposal (#112)
- Log: [decisions log](../decisions-log.md)

## Context

Listeners could not see what they had played. The data is already there: every play sends a `start` and an `end` event to `POST /listens` (D-042), and raw events stay 180 days before they roll up into `listen_daily` (FR-108).

## Decision

- `GET /me/history` (`listMyHistory`) lists the caller's listening history, newest first, keyset paginated by `(occurred_at, id)` of the event. It is private to the caller.
- One entry per `start` event, so a track skipped after two seconds and the track playing now are in it. Starts of the same track in a row (a pause and resume, a replay) are one entry, at the latest of them. An entry carries the track and `played_at`, the client time of that start.
- Tracks the caller may no longer see are left out, and the starts around them fold as if they were not there.
- It reaches back 180 days, as far as raw events do. The daily roll-up has no time of day and is not read.
- Read only: no entry can be removed and the history cannot be cleared. Account deletion and the data export (D-059) stay the ways to remove and take the data.
- No migration: the query uses the existing `(user_id, occurred_at DESC)` index.
- The web page `/history` groups entries by the listener's local day ("Today", "Yesterday", then the date) with the time of each listen, and loads 50 at a time. A play from it is sent with source `playlist`, as from the likes page.

## Reason

Every start is what a listener remembers playing, including the one they skipped; folding repeats keeps a paused or replayed track from filling the list. Reading the existing events needs no new table and no change to how clients send them. Removing history would change play counts and the taste behind For you, which needs its own decision.

## Alternatives considered

- **Only plays of 30 seconds or more (FR-065):** a cleaner list, but a track shows only after it ended, and the one playing now is missing.
- **One row per track with its last listen and play count:** a "recently played" shelf, not a history.
- **Clearing the whole history, or single entries:** changes play counts and recommendations; left for a later issue.
- **A source `history` for plays from the page:** changes the API pattern and D-042's sources for no gain in recommendations.

## Consequences

- The window that folds repeats runs over all of the caller's visible starts in the last 180 days on every page: fine for this MVP's size, to be revisited if a listener has hundreds of thousands of events.
- `played_at` is client time, as `occurred_at` is everywhere: a device with a wrong clock files its listens on the wrong day.
- The Android app shows the same list on a History screen in the menu, grouped by local day with the time of each listen and played with source `playlist`.

## Sources

- Issue [#112](https://github.com/Gemmon/Watify/issues/112)
- [FR-064, FR-108 and FR-110](../requirements/functional.md)
- [D-042](0042-likes-and-listen-events.md), [D-059](0059-profile-account-deletion-and-export.md)
