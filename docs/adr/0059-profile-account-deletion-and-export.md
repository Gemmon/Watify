# D-059. Profile, account deletion and data export

- Status: proposed
- Date: 2026-12-07
- Decided by: proposed by the worker for #16 (claude-code), waiting for the user's review
- Log: [decisions log](../decisions-log.md)

## Context

#16 gives every user control of their own account (D-029, D-009): a profile they can edit, a changed email or password, a download of their data, and deletion of the account with everything they posted. Google Play requires in-app deletion and a public deletion page. Profiles are user-generated content, so they need reporting, blocking and moderation hooks; those exist from #26 (D-043: `target_type = user`, `clear_profile`, `profile_visible`). The baseline schema already chose every `ON DELETE` so that deleting the `users` row leaves no row naming the user: owned rows cascade, listen events and evidence keep their row with the key set to null. What was open: what exactly deletion does to comments, reports and the moderation log (D-054 made comment deletion soft), how storage is cleaned, how the user proves who they are, what the export holds, and how email and password changes behave. No schema change is needed.

## Decision

**Profile.** `GET /me` (own profile with a presigned avatar link, `has_password`, `terms_accepted`, role) and `PATCH /me` (`display_name` 1 to 50 characters, `bio` up to 500, `avatar_id`; only fields sent change, `null` clears the bio and the avatar). The word filter of D-054 (`COMMENT_BLOCKED_WORDS`) applies to the display name and the bio (422). A display-name change enqueues `search.reindex_owner_tracks`. A bio and avatar a moderator cleared can be edited again; the moderator's other tools (report, warn, ban) still apply.

**Avatar.** `POST /me/avatar` returns a presigned PUT (same lifetime and shape as track uploads, D-017) for a new object `avatars/<user id>/<random id>`. `PATCH /me` with that `avatar_id` checks the object (at most 5 MB, JPEG, PNG or WebP by its first bytes; anything else is deleted and answers 422, a missing object 409 `avatar-not-uploaded`), then points the profile at it and deletes the previous object. The profile shows the old avatar until then.

**Email change.** `POST /me/email` (password required) mails a link to the new address and always answers 202: a taken or banned address gets the "someone tried to sign up" notice or nothing, so it does not reveal accounts (D-034). The account keeps its old address until `POST /auth/email/confirm` consumes the token (random 256-bit, SHA-256 stored, 24 hours, once; a newer request voids older links). The confirmation page does not need a session, like email verification. The old address receives a notice.

**Password change.** `POST /me/password` (current password required) sets the new password, revokes every refresh token and returns a new token pair for the caller, as a reset does (answers open question 3 of the requirements: both a password reset and a password change sign out everywhere).

**Re-authentication.** The password is the confirmation for email change, password change and deletion (a wrong one is 403 `wrong-password`, not 401, so a client does not read it as an expired token), limited to 10 tries per 15 minutes per user. An account without a password (Google sign-in, #15) is refused with 403 `password-required` and must first set one through "forgot password", whose emailed link proves the mailbox; this keeps Play's deletion path open for it without a second re-authentication mechanism. #15 may add a Google re-check on top.

**Deletion, in two steps.**

1. `DELETE /me` (body: the password; banned accounts may delete too, others' sign-in rules stay): in one transaction it writes the `banned_identities` row if the account had an upheld copyright strike (reason `copyright_strikes`) or is banned (reason `ban`): SHA-256 of the trimmed, lower-cased email and the strike count, nothing else; sets `status = 'deleted'` (every `watify.visibility` condition hides the account at once; login and refresh refuse it); revokes all refresh tokens and email tokens; enqueues `accounts.delete_account` with the user id as its queueing lock. It answers 202. There is no grace period: the user confirmed with their password and the account is unusable from that moment, so a delay would only keep data we are asked to remove. The email stays on the closed row until the job ends, so it cannot be registered meanwhile.
2. The job `accounts.delete_account` (idempotent; safe to run twice) first deletes the storage prefix of every track the user owns (`tracks/<id>/`, which holds original, stream, covers, peaks) and `avatars/<user id>/`, looping until a listing shows no new track; then, in one transaction, removes rows and finally the `users` row. A run that finds no user returns `gone`; a user whose status is not `deleted` is never touched. A periodic job `accounts.requeue_deletions` queues the job again for a `deleted` account older than 5 minutes that has no waiting or running job (it was lost or failed).

**What deletion does to each kind of data.**

| Data | Result |
|---|---|
| Profile, email, password hash, Google identities, refresh and email tokens, terms acceptances | Deleted (cascade) |
| Tracks, their files, analysis, embeddings, overrides, stats | Deleted; objects first, rows by cascade |
| Likes the user gave; likes on their tracks | Deleted; the like counts of other people's tracks the user liked drop by one in the same transaction |
| Playlists the user owns | Deleted |
| Their tracks inside other people's playlists | Removed from those playlists; positions stay contiguous (D-052), done under the playlist row locks |
| Follows and blocks in both directions | Deleted |
| Comments the user wrote, comments on their tracks, and the replies under their comments (including soft-deleted ones, D-054) | Deleted. Other people's replies under a deleted comment go with it, as D-054 already hides them when the parent is deleted; a hard delete here is the "delete the whole account and its content" of D-029, and D-054's soft delete is for single comments |
| Listen events and daily counts the user produced on other people's tracks | Kept with `user_id` set to NULL: irreversibly anonymised, feeding aggregate statistics; those on their own tracks go with the tracks |
| Reports the user filed | Kept with `reporter_id` NULL (evidence for the content they reported) |
| Reports about the user's profile, tracks, playlists or comments, and the moderation actions on them | Deleted: the target no longer exists and the strike outcome lives on in `banned_identities`; strikes cascade |
| Audit log | Kept for what was done and when: rows whose target was the user or their content lose the target id and the `user_id`, `note`, `report_id` and `moderation_action_id` keys in `details`; rows where the user was the actor lose the actor (FK to NULL); one `account.deleted` row without actor or target is added |
| `banned_identities` | Written only for an upheld strike or a ban; holds the hash, reason and strike count; registration refuses a matching email in any letter case (D-029); Google sign-in (#15) must call the same `banned_identity` check |
| Database backups | Keep the data until they expire, 14 days (D-028) |

**Export.** `GET /me/export` returns one JSON document (`attachment`, `Cache-Control: no-store`, 5 per hour per user): `format_version`, `exported_at`, profile (with a one-hour avatar link), accepted terms, tracks metadata with the user's corrections, likes, playlists with their entries, follows (following and followers as ids only), blocked users, comments, onboarding genres, and reports filed. It is built synchronously: a user's data is small at this scale, and the issue asks for the response to be the JSON, so no job and no presigned download. Not included: audio files (the uploader has them and originals are deleted a week after processing, D-016) and listening events (up to 180 days of rows kept for statistics, not content the user wrote). This answers open question 8 of the requirements for the MVP; the privacy policy draft lists the same contents.

**Public deletion page data.** `GET /account-deletion` is a public, static JSON document (what is deleted, what is kept and why, the steps, the 14-day backup retention) that the web page (#34) and the Android screen render, so the wording lives in one place. The deletion itself is `DELETE /me` after signing in.

## Reason

Hard deleting the `users` row last, with objects deleted first, is what the baseline schema and `data-model.md` were built for, and it makes "no row references the user" something a test can state with the catalog's foreign keys. Closing the account first and doing the heavy work in a job gives an immediate, user-visible deletion and a job that can fail and retry without leaving the account half usable. Hard deleting comments that have replies costs other people some replies but follows D-029 and D-054, and a tombstone would need a nullable author and a schema change for a case this small. Keeping reports about deleted content would leave rows pointing at nothing and free text about a person who asked to be forgotten; the repeat-infringer rule survives through `banned_identities`. Requiring the password, with "forgot password" as the way in for Google accounts, reuses the mailbox proof that already exists instead of building a re-auth session concept before #15 shows what Google gives us. A synchronous export is the least moving parts that meets FR-020.

## Alternatives considered

- A grace period (for example 14 days) with a restore option: friendlier for mistakes, but keeps data the user asked to remove, needs a restore path and a second scheduler, and the password prompt already guards against accidents.
- Anonymising instead of deleting (keep rows with a "deleted user" placeholder): keeps threads intact, but leaves content and metadata that GDPR erasure covers.
- Keeping comments with replies as tombstones: preserves other people's replies; needs a schema change (nullable author) and a rule for what the tombstone shows.
- Keeping reports and moderation actions about deleted content: more evidence, but dangling ids and moderators' free-text notes about a deleted person.
- A JWT `auth_time` and "signed in within 5 minutes" instead of the password: no password to type for Google users, but access tokens renew from a refresh token without any re-authentication, so it proves little; revisit with #15.
- The export as a job with a presigned URL or an email link: needed when the data is large; not at this scale. The code is a single function, so moving it into a job later is local.
- Including listening events and audio in the export: more complete, much larger, and the policy draft does not promise it.

## Consequences

- An in-flight presigned upload (draft cover or audio, up to 15 minutes) can still write an object after the storage sweep; such an orphan under a deleted track's prefix is not reachable and not billed beyond the free tier, and the periodic stale-draft cleanup does not see it because its row is gone. A later storage-reconciliation job could remove it; not part of this decision.
- Replies by other people under a deleted comment are deleted with it.
- Like counts of tracks the user liked are lowered at deletion; the nightly job recomputes them anyway.
- The deletion job's identity check needs the email until the end, so the deleted row keeps it for the minutes the job takes.
- A banned person can delete the account through `DELETE /me`, which accepts banned accounts; every other endpoint still refuses them.
- The privacy policy draft (#27) should state that reports a user filed are kept without their name; it already lists the other retention points.
- Google sign-in (#15) must refuse a banned identity with `service.banned_identity` and, for accounts that sign in only with Google, tell them to set a password before deleting or changing the email.
- The web helper `web/src/lib/current-user.ts`, which reads the token's `sub` claim, can switch to `GET /me` later; this change does not touch the web app.
