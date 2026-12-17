# D-029. Moderation and legal baseline for user-generated content

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)
- Amended: 2026-12-03 (PR #54 review): moderation covers playlists and profiles, the first admin comes from a CLI, and deletion after a strike or ban keeps a hashed banned identity.

## Context

D-009 makes Watify a user-generated-content app. Google Play's UGC and account-deletion policies apply now; Apple's guidelines 1.2 and 5.1.1(v) apply when iOS ships.

## Decision

Terms of use (uploader warrants rights; versioned; accepted before the first upload or comment), privacy policy, copyright and takedown policy with a contact address; report a track, comment, playlist or user profile; block user (hides content both ways); admin role with a moderation queue (remove and restore tracks, comments and playlists; clear a profile's bio and avatar; warn; ban; every action logged), the first admin promoted only from the command line (`python -m watify.admin promote <email>`, logged). [D-081](0081-user-management.md) allows existing active admins to manage later role assignments through the API. The moderation baseline also includes the repeat-infringer rule (3 upheld copyright strikes = upload ban); in-app account deletion that deletes the whole account and its content, plus a public web deletion page; deleting an account with an upheld strike or a ban keeps a `banned_identities` row (SHA-256 of the normalised email, reason, strike count), and registration and Google sign-in refuse a matching email; personal data export; a basic word filter on comments.

## Reason

These are store requirements for UGC apps and the minimum to handle infringing uploads responsibly.

## Alternatives considered

- Launch without moderation tools (rejected by store rules)

## Consequences

- Legal texts are drafted by a worker but approved by the owner (waiting issue).
- Not legal advice: the owner decides whether a lawyer reviews the texts.
- Account deletion keeps listen events only after irreversible anonymisation (the user reference is removed), so they no longer relate to the person; the owner confirms this with the legal texts (#28). Wording aligned on 2026-11-22 after the docs-writer review (results/docs-writer.md, Disagreements and gaps).

## Sources

- [results/mobile-researcher.md](../../results/mobile-researcher.md)
- <https://support.google.com/googleplay/android-developer/answer/9876937>
- <https://support.google.com/googleplay/android-developer/answer/13327111>
