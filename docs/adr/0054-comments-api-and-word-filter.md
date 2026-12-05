# D-054. Comments: one reply level, soft delete, in-memory word filter and rate limit

- Status: accepted
- Date: 2026-12-05
- Decided by: user at review (2026-12-05), on the worker's proposal
- Log: [decisions log](../decisions-log.md)

## Context

#21 adds comments on tracks (D-009). Every feature that lets users publish must ship with reporting, blocking, moderation hooks and terms accepted before posting (D-029). The `comments` table (parent, author, body, `removed_at`, `edited_at`), the `comment_visible` condition, reports on comments, and moderator removal and restore already exist from #26 (D-043); what is missing is the API, the word filter and the rate limit.

## Decision

- **Endpoints.** `GET /tracks/{id}/comments` (public, signed-out allowed), `POST /tracks/{id}/comments`, `PATCH /comments/{id}`, `DELETE /comments/{id}`. A reply is a `POST` with `parent_id`; replies go one level deep (a reply to a reply, or a parent on another track, answers 422).
- **Reading.** First-level comments in keyset pages, oldest first, `(created_at, id)`; each carries its visible replies (at most 100, oldest first) in `replies`, so one request draws a page. Everything goes through `comment_visible`: removed comments, comments of blocked users (both ways), comments of inactive authors and comments on tracks the viewer cannot see are left out; a hidden first-level comment hides its replies, and so does a deleted one (see Delete). The author still reads their own comment removed by a moderator (`removed: true`) and cannot edit it (409).
- **Terms.** Posting and editing use `require_current_terms` (403 `terms-not-accepted`). Reading, deleting, reporting and blocking do not need it.
- **Delete.** The author or the track's owner deletes; it is a soft delete (decided at review): migration 0007 adds `comments.deleted_at` and `deleted_by` (FK to users, `ON DELETE SET NULL`), expand only, and `DELETE /comments/{id}` sets them. `comment_visible` hides a deleted comment from everyone, its author included, and hides the replies under a deleted first-level comment with it (the replies keep their own rows and `deleted_at` stays null; the simpler of the two options, as against showing a "[deleted]" stub). Deleting twice answers 204 for the author or owner; editing or replying to a deleted comment answers 404. Open reports on it stay open, and the moderation queue, which reads `comments` directly, still shows its text, so evidence survives. Moderator removal stays `removed_at` and restorable; a moderator's restore never undoes a user's deletion. Anyone else gets 403, a comment the caller cannot see 404.
- **Word filter.** `COMMENT_BLOCKED_WORDS`, a comma-separated list of words or phrases (empty by default: no filter, the team fills it in the deployment). Text and entries are folded (case, accents, punctuation to spaces) and matched as whole words, so `class` is not caught inside `classic`. A match answers 422 on post and on edit. The list is in the environment (D-006), not the database.
- **Rate limit.** Posts and edits share one budget per user: 10 per 5 minutes, in the in-memory `RateLimiter` of the auth endpoints, 429 with `Retry-After`. It counts after the track is found and before the filter, so retrying filtered text counts too.
- **Reporting and blocking.** No new endpoints: `POST /reports` with `target_type = comment` and `PUT /users/{id}/block` from D-043; the web client offers both on every comment that is not the caller's own.
- **Web.** A `Comments` component on the track page: text only (never rendered as HTML), inline post, reply, edit, delete, report and block forms with confirmation, and an "Accept the terms" step when posting is refused for them.

## Reason

One request per page of the thread keeps the track page to one extra call, and a one-level tree needs no recursion in SQL. A soft delete by the author or track owner keeps the evidence behind a report and lets moderators see what was said, at the price of two columns and one more term in the visibility condition; a moderator's removal and a user's deletion stay separate so a restore cannot bring back what its author took down. A configurable whole-word list stops the obvious cases at no cost and cannot produce the "Scunthorpe" false positives that substring matching does; it is a first filter, not moderation (reports and moderators are). The in-memory limiter is the one D-034 already chose for one API machine; a restart only ever errs towards allowing.

## Alternatives considered

- Flat list with `parent_id`, the client nests: a page could split a thread from its replies.
- Hard delete of the row and its replies, resolving open reports: no new column, but the text is gone for moderators and a report loses its evidence. Chosen first, rejected by the owner at review.
- A tombstone ("[deleted]") that keeps the replies visible: keeps the thread shape, but shows replies under a comment that no longer exists; hiding the replies is simpler and consistent.
- Word list in the database with an admin screen: more moving parts than a team of a few people needs for an MVP.
- Substring matching: catches spaced-out or glued words, and also innocent words.
- A database-backed rate limit: survives restarts and several machines, at a write per comment; revisit with the VPS move, as for D-034.

## Consequences

- With several API processes the limit is per process, as for sign-in.
- Deleted comments stay in the database, readable only through the moderation queue, until a later retention job removes them (not part of this decision).
- A new report on an already deleted comment answers 404, like any hidden target; reports filed before the deletion stay open for a moderator.
- The filter list is empty until the deployment sets `COMMENT_BLOCKED_WORDS`.
- A comment hidden by a block or a deletion hides its replies for that viewer, even replies by people they did not block.
