# D-052. Playlists: locked contiguous positions, owner changes behind terms

- Status: accepted
- Date: 2026-12-05
- Decided by: user at review (2026-12-05), on the worker's proposal
- Log: [decisions log](../decisions-log.md)

## Context

#19 adds playlists on the `playlists` and `playlist_tracks` tables the baseline already created (the primary key of `playlist_tracks` is deferred for reorders). Playlists are user-generated content (D-009, D-029): reporting, blocking and moderator removal exist already (D-043, `playlist_visible`), and posting needs accepted terms.

## Decision

- **Endpoints.** `POST /playlists`; `GET`, `PATCH` and `DELETE /playlists/{id}`; `GET /playlists/{id}/tracks` (keyset on position); `GET /me/playlists` and `GET /users/{id}/playlists` (keyset on `(created_at, id)`); `POST /playlists/{id}/tracks` (append, 201 with the position); `DELETE /playlists/{id}/tracks/{position}`; `POST /playlists/{id}/reorder` with `from` and `to`.
- **Who.** Creating, renaming, adding and reordering need accepted terms (`require_current_terms`); removing an entry and deleting need only sign-in, so a user who has not accepted new terms can still clean up. Only the owner changes a playlist; anyone else gets 404. Reading applies `playlist_visible`: public, not removed, owner active, no block either way; the owner always sees their own.
- **Positions.** Every change locks the playlist row (`SELECT ... FOR UPDATE`) and keeps `position` contiguous from 0 in that transaction: append uses the current count, removal deletes and shifts later entries down, reorder moves one entry and shifts those between by one in a single `UPDATE` (the deferred primary key allows the temporary duplicate). `from` or `to` outside `0..count-1` is 422.
- **Limits.** A title is 1 to 100 characters after trimming; a playlist holds at most 500 tracks (409); the same track may be added more than once.
- **Tracks.** Only a track the owner may see (`track_visible`) can be added. The listing applies `track_visible` for the viewer, so a track that became private, unpublished or blocked is left out and `position` skips; `track_count` counts stored entries.
- **Moderation.** A playlist a moderator removed is 404 for everyone but the owner, who sees it with `removed: true` and cannot change or delete it (403); restoring is the existing admin action. Reports on public playlists already exist (#26).
- No schema change.

## Reason

A row lock per playlist serialises concurrent edits without retries and keeps positions gap-free, which the clients and the player queue rely on. The deferred key makes reorder one statement. Exposing stored positions lets a client remove an entry exactly. Freezing a removed playlist keeps the reported content as evidence. Cleaning up without current terms avoids trapping content a user wants gone.

## Alternatives considered

- Fractional or linked-list ordering: no contiguity to assert, and harder to read back in order.
- Delete and reinsert on reorder: more statements and a window with missing rows.
- Unique tracks per playlist: surprising for a listener who wants a track twice.
- Placeholders for hidden tracks: leaks that a hidden track exists.
- Letting the owner delete a removed playlist: removes the evidence of a report.
