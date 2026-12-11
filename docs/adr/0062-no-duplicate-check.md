# D-062. No duplicate or known-recording check on upload

- Status: accepted
- Date: 2026-12-11
- Decided by: the owner, 2026-12-11 ("we don't care if there are copies")
- Supersedes: [D-019](0019-duplicate-and-copyright-detection.md)
- Log: [decisions log](../decisions-log.md)

## Context

D-019 planned a duplicate check on every upload: a SHA-256 of the original and a Chromaprint fingerprint compared with other Watify tracks, and an AcoustID lookup for known released recordings, with any match held for review. Issue #12 (#15 in this repository) built it, but before it was merged the owner decided that copies do not matter for Watify.

## Decision

- Watify does not check uploads for copies. There is no fingerprinting, no comparison with other tracks and no AcoustID lookup. Processing ends in `ready`, `rejected` or `failed`, never in `held_for_review` by itself.
- fpcalc is not added to the worker image, and no AcoustID key or account is needed.
- What stays: the `held_for_review` status, `tracks.matched_track_id`, `track_files.sha256` and `track_files.fingerprint`, and the moderation queue's support for held tracks. The SHA-256 is still stored because the transcoder computes it anyway. None of these costs anything, and dropping the unused columns can wait for a later contract migration.
- Copyright complaints go through the report and takedown process (D-029), as they always would have for covers, remixes and anything the check missed.

## Reason

The owner does not want copies held. The check would add fpcalc to every image, a moderation step for each copy and, for AcoustID, a third-party service that sees audio fingerprints. It would also add an account and a key that hold only for non-commercial use. None of that is worth it for a small closed beta, where the report and takedown process already covers copyright.

## Alternatives considered

- **The check as built for #12** (SHA-256, fingerprint bit error rate, AcoustID behind a flag): works, but nobody wants its result.
- **Only the exact SHA-256 check:** cheap, but still holds copies, which is what the owner does not want.

## Consequences

- The same file can be uploaded and published more than once, by one user or by several.
- The privacy policy no longer names AcoustID as a processor or lists a file fingerprint, and the copyright policy no longer promises automatic checks (both still drafts for #28).
- Issue #15 (split #12) closes as not planned; its branch `feat/issue-15-duplicates` is kept only as a reference.
- FR-041, FR-042 and NFR-046 are dropped; FR-079's queue keeps working for any held track.
