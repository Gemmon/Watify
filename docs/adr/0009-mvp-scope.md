# D-009. MVP scope including social features

- Status: accepted
- Date: 2026-11-22
- Decided by: user (store rules: results/mobile-researcher.md section 3)
- Log: [decisions log](../decisions-log.md)

## Context

Beyond the core (accounts, upload, listen, genre/BPM grouping, search, recommendations) the user chose which social features ship in the MVP.

## Decision

MVP scope: accounts; upload; streaming playback; automatic genre and BPM grouping; search; recommendations; plus likes, playlists, following users (with a feed of new uploads) and comments on tracks.

## Reason

User's choice. Comments and public uploads make Watify user-generated content: Google Play's UGC policy then requires terms accepted before posting, in-app reporting, blocking and moderation, so these join the MVP too.

## Alternatives considered

- Smaller MVP without comments and follows

## Consequences

- Moderation baseline is part of the MVP (D-029).
- Likes, completions and skips feed the recommender (D-021).

## Sources

- [results/mobile-researcher.md](../../results/mobile-researcher.md)
