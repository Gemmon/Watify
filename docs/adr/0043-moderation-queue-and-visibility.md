# D-043. Reports, blocks, the moderation queue and one visibility condition per content kind

- Status: accepted
- Date: 2026-12-04
- Decided by: user at review (2026-12-04), on the worker's proposal
- Log: [decisions log](../decisions-log.md)

## Context

D-029 requires reporting, blocking, an admin role with a moderation queue, a repeat-infringer rule and an audit log. D-037 left one read filter for tracks (`track_visible`) for #26 to extend. Comments (#21) and playlists (#19) have tables but no API yet, and the read paths #19 to #25 are built in parallel, so the way they hide blocked users and removed content has to be fixed now.

## Decision

- **Visibility.** `watify.visibility` has one SQL condition per kind of content: `track_visible`, `comment_visible`, `playlist_visible`, `profile_visible`, and `not_blocked_with(user_column)` for lists that only need the block rule. Every read path adds the condition for the rows it returns and passes `visibility_params(viewer_id)`. Blocks hide both ways (the viewer blocked the owner, or the owner blocked the viewer). Removed content is hidden by the same conditions (`removed` track status, `removed_at` on comments and playlists). The owner sees their own rows, removed or not, so they can read the status; a comment is also hidden when its track is. Content of an owner whose account is `banned` or `deleted` is hidden from everyone else. Blocking a user also deletes follows between the two.
- **Reports.** `POST /reports` takes `target_type` (`track`, `comment`, `playlist`, `user`), `target_id`, `reason` and optional `details`. The target must be visible to the reporter (404 otherwise, so reports cannot probe hidden content); reporting your own content is 422; reporting a target again while the reporter's earlier report is open returns that report (200).
- **Blocks.** `PUT` and `DELETE /users/{id}/block` (204, idempotent) and `GET /me/blocks` (keyset pages) so a client can offer to unblock.
- **Queue.** `GET /admin/moderation` lists open reports and `held_for_review` tracks, oldest first (`state=resolved` lists resolved reports, newest first, where a moderator finds a target to restore). Each item carries the target's type, id, owner, a label and its state.
- **Actions.** `POST /admin/moderation/{target_id}/actions` with `target_type`, `action`, optional `note` and `report_id`. `{id}` is the target's id, not the report's, so a track nobody reported, or a removed one, can still be acted on. Actions: `remove` and `restore` (tracks, comments, playlists; restoring a held track clears the hold to `ready`, a removed track that was published returns to `published`, otherwise `ready`; `restore` on a user lifts a ban), `clear_profile` (bio and avatar; the avatar object is deleted after the commit), `warn` (recorded only), `ban` (account `banned`, refresh tokens revoked; admins cannot be banned), `uphold_copyright_strike` (tracks only). An action that does not fit the target type is 422; one the target's state does not allow is 409. Every action writes `moderation_actions` and `audit_log` in the same transaction and resolves every open report on the target. Track status changes only through `change_status`.
- **Strikes.** Upholding a strike records it against the track's owner, removes the track when the state machine allows it (a draft or rejected track stays), and sets `users.upload_banned` at the third (`STRIKES_FOR_UPLOAD_BAN`, in `watify.domain.moderation`). One strike per track. A banned uploader gets 403 `upload-banned` on `POST /tracks`, `POST /tracks/{id}/complete` and `POST /tracks/{id}/publish`; the account otherwise works. Strikes and bans surviving deletion through `banned_identities` stay with #16.
- **Admin role.** `require_admin` reads `users.role` on every request. The first admin comes only from `python -m watify.admin promote <email>`. The CLI logs a new promotion as `admin.promote` with the target user ID and no actor or email. [D-083](0083-user-management.md) allows active admins to manage later role assignments through the API.
- No schema change: migration 0001 already has every column and table.

## Reason

One condition per kind, built from one block rule, means a read path that forgets blocks cannot be written by copying the wrong snippet, and the blocks rule changes in one place. Addressing actions by target id fits the cases the queue cannot list (restore, direct action) with one endpoint. Doing the removal inside the strike keeps the repeat-infringer rule from needing two clicks. Refusing the upload at every step, not just at `POST /tracks`, stops a draft made before the ban from being completed or published.

## Alternatives considered

- One generic `visible(kind, alias)`: one function to document, but a call site then names a string instead of importing a function the type checker and tests can see.
- Action endpoint keyed by report id: cannot restore or act on content without a report, and held tracks have none.
- A uniqueness constraint on open reports: needs a migration for a rule the service enforces well enough at this size.
- Letting moderators read content through the visibility helpers: removed content would need a moderator exception in every helper; the queue carries what a moderator needs instead.

## Consequences

- #19, #21, #22, #23 and #24 call the helpers (see the module docstring of `watify.visibility`) and test their own filtering; #26 tests the helpers themselves.
- Hidden comment replies: a reply under a removed comment is not hidden by `comment_visible`; #21 decides how a thread shows a removed parent.
- No notification reaches a warned user in the MVP; `warn` leaves the record.
- Reports have no rate limit; repeated reports of one target by one user collapse into one.
