# D-075. Editing a track, renewing an upload and discarding a draft

- Status: accepted
- Date: 2026-12-16
- Decided by: main agent's recommendation, for review
- Log: [decisions log](../decisions-log.md)

## Context

The web client will send a file as soon as it is picked, while the user still types the title (D-082, U7). The API had no way to change a track after `POST /tracks`. An upload whose 15-minute link expired needed a new draft, and each draft counts towards the 20 a day. Since D-074 the server also finishes every draft whose file has arrived, so it must know when the user has not pressed Upload yet.

## Decision

- **`details_pending`.** `POST /tracks` can create a draft whose details are not final. Until `PATCH /tracks/{id}` sends `details_pending: false`, the worker does not look for the file and `complete` answers 409 `upload-details-pending`. A draft left like this is deleted after 24 hours. Clients that do not send the field see no change.
- **`PATCH /tracks/{id}`** changes title, description, tags, visibility, `publish_when_ready` and `details_pending`, with the rules of `POST /tracks`. Fields left out stay; `null` clears only the description. It needs what uploading needs (terms, no upload ban). It updates search and the genre counts at once.
- **States.** Editing works in every state except `rejected` (nothing is left to describe) and `removed` (it stays as the moderator saw it, like a removed playlist). Those answer 409 `illegal-transition` with `track_status`.
- **`publish_when_ready` in a PATCH.** The row's lock puts the edit before or after the end of processing. Before, the worker follows it. After, turning it on publishes a `ready` track in the same request, and turning it off for a published track is a 409. Sending the value it already has changes nothing, so a track a moderator cleared still waits for Publish.
- **`POST /tracks/{id}/renew-upload`** answers the same body as `POST /tracks`, for the same draft, with links that work for another 15 minutes. The client sends the content types again and can ask for a cover link it did not ask for before. It does not touch the quota. It works while the draft is younger than 24 hours; then 410 `upload-draft-expired`.
- **`DELETE /tracks/{id}`** discards a draft and its objects; any other state is a 409. Five discarded drafts in 24 hours are free, further ones count towards the daily quota. A `discarded_uploads` row remembers the draft for a day. The periodic clean-up then deletes the storage prefix once more, because a PUT still running at the time of the DELETE stores its file afterwards.

## Reason

- A flag that the client clears says what the server cannot guess: whether the user meant it. It is off by default, so nothing changes for existing clients.
- An age limit bounds renewals without a counter: one draft is one object, and it lives a day at most.
- Counting every discard would punish someone who picks the wrong file; counting none would allow any number of uploads a day. Five free ones raise the most a user can send from 20 to 25 drafts a day.
- A row of its own keeps discarded drafts out of every query on `tracks`.

## Alternatives considered

- **Create the draft only when Upload is pressed.** Then nothing can be sent while the user types.
- **Any PATCH releases the draft.** A client could not save details early, and the meaning would be hidden.
- **Ignore `publish_when_ready` after processing.** The answer would show a promise that nobody keeps.
- **A limit on the number of renewals.** Another column, and the age limit already bounds the cost.
- **A `discarded` track status.** Every read and the previous release would have to know it.

## Consequences

- A user who may no longer upload cannot hide a published track either; correcting genre and BPM (D-055) has the same rule.
- A presigned stream or cover URL handed out before a track became private works until it expires, at most 1 hour.
- `published_at` does not change when a private track becomes public, so it does not move up in the feed.
- A file picked and then left by closing the page counts towards the quota: nobody sends the DELETE.
- An edit of a track that is held for review is allowed while a moderator looks at it.
- A cover that was already sent cannot be taken back without discarding the draft.
- Migration 0012 adds `tracks.details_pending` and the table `discarded_uploads`.

## Sources

- D-017, D-037, D-052, D-055, D-082, D-074
- [Issue split](../plan/uploads-split.md), U6 and U7
