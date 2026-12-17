# D-083. User management and timed suspensions

- Status: accepted
- Date: 2026-12-16
- Decided by: the owner (#116); implementation choices approved by the owner on 2026-12-17 (PR #140)
- Amends the CLI-only role assignment in [D-029](0029-moderation-baseline.md) and [D-043](0043-moderation-queue-and-visibility.md)

## Decision

An admin can search for an account and act on it directly. Search terms containing `@` match only exact case-insensitive email on accounts that have yet to be deleted. Other terms use trigram display-name search. The two directory reads are admin-only and send `Cache-Control: no-store`. `admin.view_user` records the actor and target UUID on detail reads. Each successful directory page produces one event with the actor, null target ID and the number of email addresses returned, including zero on an empty page. Search terms and email values stay out of audit events, request logs, browser navigation and error reporting. Deleted accounts have no email in these responses.

The first admin comes only from `python -m watify.admin promote <email>`. This amends D-029 and D-043 by allowing existing active admins to promote active accounts and demote other admins through `PUT /admin/users/{id}/role`. Role changes lock the target and active admins in UUID order and recheck the actor under those locks, so concurrent mutual demotion can only succeed once. For the last-admin check, only admins with active accounts count. Self-demotion always answers 409. An admin's account deletion takes the same locks and requires a replacement before the final active admin can delete their account; deleting any other account takes no admin locks.

**Ban and suspension both refuse any admin target, including the caller.** They revoke refresh tokens and hide the account and its content. Suspension runs for 1 to 365 days. The admin may replace a suspension or make it permanent. A permanent ban has a null deadline and must be restored explicitly. A correct password unlocks the login notice with the deadline and the latest user-facing reason. The reason is trimmed plain text, capped at 500 characters and stored on the action outside the internal note and audit payload.

Authentication lifts an expired suspension when it encounters it. The daily cron sweep covers inactive visitors, so their content can stay hidden for up to a day after expiry. Each automatic lift changes the account and records a system `restore` in one transaction. Explicit restore lifts either kind of restriction early. The existing session policy applies, including revoked refresh tokens staying revoked. Strikes and upload bans are independent. Suspension creation answers 201 so the existing 200 response retains its original action enum.

Settings shows blocks and report status. Reports display only the label allowed by the caller's current visibility, together with a coarse outcome. Moderation records the outcome on the reports it resolves: a restore (approving held content, lifting a ban) is no action taken, every other action is an action taken. For older resolutions, an action other than a restore on the same target at the resolution timestamp identifies an action taken. Otherwise the outcome is no action. Deletion keeps the existing rules for report evidence, clears the suspension deadline and erases the user-facing reason. A temporary suspension alone does not leave a permanent identity hash: an account deleted while suspended leaves one that expires when the suspension would have ended (`banned_identities.expires_at`), so the same email cannot sign up again before then (the owner's choice, 2026-12-17). The daily suspension job deletes expired hashes. Export format 2 includes role, account status, suspension deadline, user-facing notices and report outcomes.

## Reason

The directory lets admins intervene before a report is filed. Timed restrictions give users a clear return date, and locking preserves an active administrator for recovery. The reports view lets users follow up while honoring the visibility rules for the reported content.

## Owner approval

On 2026-12-17 the owner approved the implementation choices above, that a suspended account's content can stay hidden up to a day past the end when its owner does not log in, and the suspension wording in the draft terms and privacy notice. The contact address and the legal texts as a whole are still approved in #28; until then the login notice links to the terms, which contain a contact placeholder.
