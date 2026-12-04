# D-037. Upload API and track state machine details

- Status: accepted
- Date: 2026-12-04
- Decided by: user at review (2026-12-04), on the worker's proposal
- Log: [decisions log](../decisions-log.md)

## Context

D-017 fixes the upload flow (one presigned PUT, content type pinned, 15 minutes, HEAD check at completion, 200 MB) and plan.md § 4 lists the track states and a per-user daily quota. #9 has to settle what D-017 and the plan leave open: the endpoints and their answers, which transitions between the nine states are legal, what counts against the quota, what happens to a draft whose URL expired, how much checking `complete` does before the worker's ffprobe (#10), how processing reports back, and how every read decides who may see a track.

## Decision

- **Endpoints.** `POST /tracks` (title, description, tags, visibility, the original's `content_type`, optional `cover_content_type`) creates a `draft` and its `original` file row and answers 201 with presigned PUTs for `tracks/{id}/original` and, if asked, `tracks/{id}/cover-original` (JPEG, PNG or WebP, at most 10 MB), each with the exact headers to send and `expires_at`. `POST /tracks/{id}/complete` checks the upload and answers the track. `GET /tracks/{id}` answers the track with its status, the active analysis and presigned GET URLs (1 hour) for covers and peaks. `POST /tracks/{id}/publish` publishes a ready track. Creating, completing and publishing need the current terms (`require_current_terms`, D-029); reading needs no sign-in.
- **Content types.** The original's declared type must be `audio/*`, `application/ogg`, `video/mp4` or `video/webm` (what browsers and Android report for audio files); anything else is a 422 before a URL is signed.
- **Limits.** 200 MB is read as 200 MiB (209,715,200 bytes), a constant (`watify.domain.tracks.MAX_UPLOAD_BYTES`), not configuration.
- **Complete.** HEAD gives the size; over the limit → 422 `upload-too-large`. The first 4 KB must carry an audio signature (ID3 or an MPEG/ADTS frame sync, FLAC, Ogg, WAV/RF64, AIFF, MP4/M4A other than HEIF/AVIF, Matroska/WebM, ASF, AMR, CAF, APE, WavPack); otherwise 422 `upload-not-audio`. Both delete every object of the track and set `rejected` with `status_reason` `too_large` or `not_audio` before answering. A cover that is too large or not an image is deleted and the upload goes on. On success: the original's `size_bytes` is stored, `draft` → `uploaded`, and the job `tracks.process_track` is enqueued with the track id as idempotency key, then the worker woken (`enqueue_and_wake`). A repeated call answers the track as it is (`uploaded` or later), or repeats the same 422 for a track it rejected.
- **Missing file.** While the URL is valid: 409 `upload-not-found`, still a draft. After it expired: 410 `upload-url-expired`, still a draft, because a PUT that started in time may still land; the stale-draft job removes it.
- **State machine.** `watify.domain.tracks.ALLOWED` lists every legal move: draft → uploaded | rejected; uploaded → processing; processing → ready | rejected | failed | held_for_review; ready → published | held_for_review | removed; published → held_for_review | removed; held_for_review → ready | removed; failed → processing (admin retry); removed → ready | published (moderator restore); rejected is terminal. `watify.tracks.service.change_status` is the only writer of `tracks.status`: it checks the move (`IllegalTransitionError`), updates only if the row is still in the state read (compare-and-set) and sets `published_at` the first time a track is published. Statuses stay `text` with the baseline's check constraint (D-033).
- **Processing hook.** The task `tracks.process_track` (3 retries) moves `uploaded` (or `failed`) to `processing` when a worker picks the job up, calls `TrackProcessor.process(TrackToProcess)` with no transaction open, and records the outcome in one transaction: `Ready` (duration, file rows for stream, peaks and covers, the original's SHA-256 and fingerprint, `delete_after` = 7 days for the original) → `ready`, or `held_for_review` when it carries a hold reason and matched track; `Rejected(reason)` → all objects deleted, `rejected`. An exception is retried; on the last attempt the track becomes `failed` (`processing_error`). A job for a track already past processing returns at once. Until #10 `make_processor` returns no processor and the track stays `uploaded`.
- **Quota.** `UPLOAD_DAILY_QUOTA` (default 20) tracks per user per rolling 24 hours, counting every track created in that window whatever its state; checks for one user are serialised by locking their `users` row. Over the quota: 429 `upload-quota-exceeded` with `Retry-After`, `quota` and `resets_at` (when the oldest counted track leaves the window).
- **URL lifetime.** `UPLOAD_URL_EXPIRES_SECONDS` (default 900, D-017's 15 minutes) for both PUTs.
- **Stale drafts.** The periodic job `tracks.delete_stale_drafts` (in `queue.PERIODIC_JOBS`) deletes drafts older than 24 hours with their objects, in locked batches of 100.
- **Visibility.** `watify.visibility.track_visible(alias)` is the one SQL condition every track read adds: the owner always; anyone else only when the track is `published` and `public`. Others get 404, never 403, for a track they may not see. #26 adds blocks and removals to the same function.

## Reason

- A rolling window has no midnight burst and no time-zone question; counting drafts too stops a user from filling storage with uploads they never complete.
- A signature check costs one ranged GET and turns away text, images and documents without waking a worker; it accepts every container ffmpeg commonly sees, so it does not stand in for ffprobe, which still rejects broken or too long audio (#10).
- Keeping an expired draft as it is avoids rejecting an upload that is still in flight; the 24-hour cleanup bounds what is left behind.
- One table of legal moves and one compare-and-set writer keep the API, the worker and later moderation (#26) from inventing their own transitions or overwriting each other's.
- Moving to `processing` only when a worker holds the job keeps `uploaded` meaning "waiting in the queue", which is what #10 needs to re-enqueue tracks uploaded before it existed.
- A single SQL condition is the only way #26's blocks reach every read path at once.

## Alternatives considered

- A calendar-day quota: bursts at midnight and a time zone to choose.
- Counting only completed uploads: drafts would be unlimited.
- A configurable size limit: D-017 sets 200 MB; a test reports a larger size from HEAD instead.
- Rejecting a draft whose URL expired: an upload still in flight would land on a rejected track.
- No signature check at completion, or a list of known non-audio signatures: the first wakes the worker for every junk file, the second lets unknown binary through.
- Setting `processing` at completion: hides whether a worker ever picked the job up.
- 403 for a track the caller may not see: tells strangers that a private or unpublished track exists.

## Consequences

- #10 implements `TrackProcessor` and returns it from `watify.tracks.processing.make_processor`; it re-enqueues tracks left `uploaded`, deletes originals after `delete_after`, deletes the `cover-original` object after resizing, and adds `GET /tracks/{id}/stream` behind `track_visible`.
- #12 sets `Ready.hold_reason` and `Ready.matched_track_id` (and the original's `sha256` and `fingerprint`) to hold a duplicate.
- #26 extends `track_visible` with blocks and removals and uses `change_status` for remove, restore and clearing holds.
- Clients must send the returned headers with the PUT exactly, and handle 409, 410, 422 and 429 from the upload endpoints.

## Sources

- [D-017](0017-direct-upload-presigned-put.md), [D-016](0016-object-storage-r2.md), [D-019](0019-duplicate-and-copyright-detection.md), [D-029](0029-moderation-baseline.md), [D-033](0033-schema-conventions.md), [D-035](0035-procrastinate-queue-details.md)
- [plan.md § 4](../../plan.md#4-storage-upload-and-audio-delivery)
