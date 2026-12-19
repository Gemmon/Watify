# D-102. The owner-approved legal texts ship as terms version `2026-12-19`

- Status: accepted
- Date: 2026-12-19
- Decided by: the owner, 2026-12-19 (#28)
- Log: [decisions log](../decisions-log.md)
- Amends: D-038 (the current terms version is no longer a draft)

## Context

D-038 shipped the terms of use, privacy policy and copyright and takedown policy as the draft version `2026-12-04-draft`, with square-bracket placeholders only the owner could fill. #28 waits on the owner's approval of the texts and of those values.

## Decision

- The owner approved the texts on 2026-12-19 with these values, without a lawyer's review:
  - operator: the Watify team (Zespół Watify), Warsaw, Poland; contact for everything, takedown included: notificationmail23@gmail.com; copyright contact: the Watify moderation team (Zespół moderacji Watify);
  - Polish law, the courts of Warsaw where the law allows (mandatory consumer law unaffected); supervisory authority: the President of the Personal Data Protection Office (UODO);
  - minimum age 16;
  - email provider: Google (Gmail), sending from watify.dev@gmail.com; every provider processes data under its standard data-processing terms, with no region claimed;
  - no separate database backups: the texts say so and cite Neon's restore history of about 6 hours (`docs/operations/deployment.md`); GitHub is not listed as a processor, because CI uses only test data;
  - originals: usually within a day of upload, 7 days at most when analysis fails (D-090); listening events 180 days; server logs up to 30 days; moderation records and strikes as long as the account exists, with the email hash of a banned or struck account kept after deletion as before;
  - counter-notice period: 10 working days.
- The approved texts ship as a new terms version `2026-12-19`, the way D-038 prescribes: a folder `backend/src/watify/legal/texts/2026-12-19/`, equal to `docs/legal/`, and migration 0022 inserting the `terms_versions` row. Everyone who accepted the draft accepts again before posting.
- The draft folder stays, so the API still serves its text if migration 0022 is downgraded; `docs/legal/` holds only the approved version.

## Reason

The texts stand in for the owner's commitments, so only the owner can approve them and fill what only the owner knows. D-038 already defines how a new version ships and how users accept it again; no new mechanism is needed. Stating that no backups exist keeps the privacy policy true.

## Alternatives considered

- Replace the draft folder in place: users who accepted the draft would never see the approved text, and the folder name would no longer match the version they accepted.
- Wait for a lawyer's review: the owner chose to publish without one for a non-commercial closed beta.

## Consequences

- On their next post, every existing user is asked to accept the new version (403 `terms-not-accepted` until they do); listening is not affected.
- The texts must change, as a new version, when backups are introduced (D-028, #51), when a provider changes, or when a retention period changes.
- No legal review has taken place; the texts claim none.

## Sources

- #28, #27, [D-038](0038-legal-texts-versioning.md), [D-090](0090-temporary-originals-and-audio-compression.md), [D-029](0029-moderation-baseline.md)
- `docs/operations/deployment.md` (Neon Free: 6-hour history, no real backups)
