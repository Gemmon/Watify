# D-088. Owners delete tracks and change covers after upload

- Status: proposed
- Date: 2026-12-17
- Decided by: the assignee of #122, waiting for the review of the pull request
- Log: [decisions log](../decisions-log.md)

## Context

D-075 lets the owner change a track's title, description, tags and visibility at any time, but a cover could only come with the upload, and a track could only be deleted while it was a draft (functional.md, open question 2). Owners want to fix a wrong cover and take down a track they no longer want. The audio itself is never edited: a new file is a new upload.

## Decision

- **Cover:** `POST /tracks/{id}/cover` gives a presigned PUT for `cover-original`, as an upload does, and `POST /tracks/{id}/cover/complete` checks it (JPEG, PNG or WebP, at most 10 MB; 422 otherwise) and queues `tracks.process_cover`. The worker resizes it with the same code as an upload (D-018), replaces the WebP sizes under the same keys and clears `tracks.cover_pending_since`. Until then the owner's track answers `cover_processing: true`. `DELETE /tracks/{id}/cover` removes the cover; the generated one shows. Only for `ready`, `published` and `held_for_review` tracks; a draft keeps using `renew-upload`.
- **Delete:** `DELETE /tracks/{id}` (the draft discard of D-075) also deletes a track whose upload has ended. The row goes, and with it, by cascade, its likes, comments, stats, files and listens; the track leaves every playlist and the positions close up (D-052); its objects are deleted. It is recorded in `discarded_uploads`, so it still counts towards the daily quota and objects that could not be deleted at once are deleted later. 409 while it is `uploaded` or `processing`, and for a `removed` track.
- **A reported track:** with an open report it becomes `removed` (`status_reason` `deleted_by_owner`) with `tracks.deleted_at` set. It is hidden from everyone, its owner included, cannot be restored by a moderator, and the periodic job `tracks.purge_deleted` erases it once no report on it is open, or 90 days after the deletion (D-029, as for deleted accounts).
- **No undo:** the clients ask for confirmation before deleting.

## Reason

Re-using the upload's cover path and the worker's resize keeps one way of making covers, and keeps image decoding (up to 50 megapixels) out of the 512 MB API machine. Deleting at once, not after a grace period, is what owners expect and needs no new state; only a report, which is evidence a moderator may still need, holds a track back, as it holds back content of a deleted account.

## Alternatives considered

- **Resize the cover in the API request:** simpler for the clients, but a large image would need most of the API's memory.
- **New keys for every cover version:** not needed, because every answer signs fresh URLs; it would add a key column to keep in step.
- **A trash with restore:** more states and a cleanup job for a rare wish.
- **Refuse to delete a reported track:** the owner could not take down their own upload while anyone has reported it.

## Consequences

- `tracks` gains `deleted_at` and `cover_pending_since` (migration 0017).
- The owner clause of `track_visible` and the owner's own reads leave out tracks with `deleted_at`.
- The operation `DELETE /tracks/{id}` keeps its id `discardTrackUpload`, so the generated clients do not change name.
- Deleting a track created in the last 24 hours keeps it in the quota, except that the first five discarded or deleted uploads of a day are free (D-075).
