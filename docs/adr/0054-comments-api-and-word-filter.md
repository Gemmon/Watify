# D-054. Comments: one reply level, hard delete, in-memory word filter and rate limit

- Status: proposed
- Date: 2026-12-05
- Decided by: worker on #21, waiting for the user's review
- Log: [decisions log](../decisions-log.md)

## Context

#21 adds comments on tracks (D-009). Every feature that lets users publish must ship with reporting, blocking, moderation hooks and terms accepted before posting (D-029). The `comments` table (parent, author, body, `removed_at`, `edited_at`), the `comment_visible` condition, reports on comments, and moderator removal and restore already exist from #26 (D-043); what is missing is the API, the word filter and the rate limit.

## Decision

- **Endpoints.** `GET /tracks/{id}/comments` (public, signed-out allowed), `POST /tracks/{id}/comments`, `PATCH /comments/{id}`, `DELETE /comments/{id}`. A reply is a `POST` with `parent_id`; replies go one level deep (a reply to a reply, or a parent on another track, answers 422).
- **Reading.** First-level comments in keyset pages, oldest first, `(created_at, id)`; each carries its visible replies (at most 100, oldest first) in `replies`, so one request draws a page. Everything goes through `comment_visible`: removed comments, comments of blocked users (both ways), comments of inactive authors and comments on tracks the viewer cannot see are left out; a hidden first-level comment hides its replies. The author still reads their own comment removed by a moderator (`removed: true`) and cannot edit it (409).
- **Terms.** Posting and editing use `require_current_terms` (403 `terms-not-accepted`). Reading, deleting, reporting and blocking do not need it.
- **Delete.** The author or the track's owner deletes; the row and its replies are deleted for good (`ON DELETE CASCADE`), and open reports on them are resolved in the same transaction so the moderation queue holds no dangling item. Moderator removal stays the soft `removed_at` of D-043, so it can be restored. Anyone else gets 403, a comment the caller cannot see 404.
- **Word filter.** `COMMENT_BLOCKED_WORDS`, a comma-separated list of words or phrases (empty by default: no filter, the team fills it in the deployment). Text and entries are folded (case, accents, punctuation to spaces) and matched as whole words, so `class` is not caught inside `classic`. A match answers 422 on post and on edit. The list is in the environment (D-006), not the database.
- **Rate limit.** Posts and edits share one budget per user: 10 per 5 minutes, in the in-memory `RateLimiter` of the auth endpoints, 429 with `Retry-After`. It counts after the track is found and before the filter, so retrying filtered text counts too.
- **Reporting and blocking.** No new endpoints: `POST /reports` with `target_type = comment` and `PUT /users/{id}/block` from D-043; the web client offers both on every comment that is not the caller's own.
- **Web.** A `Comments` component on the track page: text only (never rendered as HTML), inline post, reply, edit, delete, report and block forms with confirmation, and an "Accept the terms" step when posting is refused for them.

## Reason

One request per page of the thread keeps the track page to one extra call, and a one-level tree needs no recursion in SQL. Hard delete by the author or track owner needs no new column and no extra visibility rule, and the only thing it could lose, evidence for a report, is resolved with it; a moderator's removal is the case that must stay restorable. A configurable whole-word list stops the obvious cases at no cost and cannot produce the "Scunthorpe" false positives that substring matching does; it is a first filter, not moderation (reports and moderators are). The in-memory limiter is the one D-034 already chose for one API machine; a restart only ever errs towards allowing.

## Alternatives considered

- Flat list with `parent_id`, the client nests: a page could split a thread from its replies.
- Soft delete by the author with a tombstone ("deleted by the author"): keeps the thread shape, but needs a column and shows content the author wanted gone to moderators.
- Word list in the database with an admin screen: more moving parts than a team of a few people needs for an MVP.
- Substring matching: catches spaced-out or glued words, and also innocent words.
- A database-backed rate limit: survives restarts and several machines, at a write per comment; revisit with the VPS move, as for D-034.

## Consequences

- With several API processes the limit is per process, as for sign-in.
- Deleting a comment loses its text for moderators; an open report on it is resolved as moot. A reporter whose target the author deleted before a moderator looked sees no outcome.
- The filter list is empty until the deployment sets `COMMENT_BLOCKED_WORDS`.
- A comment hidden by a block hides its replies for that viewer, even replies by people they did not block.
