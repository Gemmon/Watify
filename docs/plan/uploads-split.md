# Issue split: faster uploads that do not need the page

- Plan: [plan.md § 4](../../plan.md), D-081 and D-082. Split with `split-plan`.
- **The user approved building U4 to U9 (2026-12-16)**, on local branches. Nothing is published. U-numbers are placeholders until the issues exist.
- Uploads in the Android app are not here: the Kotlin uploader (#37) can use U4, U5, U6 and U8.

| # | Title | Source | Done when | Waits on | Blocked by | Worker | State |
|---|---|---|---|---|---|---|---|
| U1 | Measure loudness once, and make uploads playable before analysing | plan.md § 4 | `pytest` passes against Postgres, S3 and ffmpeg, the stream fixtures stay within 1 LU of -14 LUFS, and analysis jobs have a lower priority than processing jobs. |  |  | claude-opus-5-5 · high | Built on `feat/faster-uploads`, not merged |
| U2 | Pick the sound: limiter and fast encoder | plan.md § 4 | The owner has listened to the A, B and C samples of four tracks and named one in the issue. | owner |  | owner | Done: B (D-072) |
| U3 | Encode with the chosen limiter and encoder | plan.md § 4 | With the chosen setting, a 4-minute track takes under 15 s on average to measure and encode on one CPU, and the loudness tests pass. |  | U2 | claude-opus-5-5 · high | Built on `feat/faster-uploads`, not merged |
| U4 | Publish when ready | plan.md § 4 | A track created with `publish_when_ready` is `published` after processing with no further request; one that is held, rejected or failed, or whose owner is upload-banned, is not. |  |  | claude-opus-5-5 · high | Built on `feat/faster-uploads`, not merged |
| U5 | The server finishes an upload whose page was closed | plan.md § 4 | A test that PUTs the file and never calls `complete` ends with a `ready` track within 5 minutes of the PUT; calling `complete` at the same time makes one processing job. |  |  | claude-opus-5-5 · high | Built on `feat/faster-uploads`, not merged |
| U6 | Edit a track, and renew an upload link | plan.md § 4 | `PATCH /tracks/{id}` by the owner changes title, description, tags and visibility, also in search; renewing an expired link keeps the same track and does not count towards the daily limit. |  |  | claude-sonnet-5-5 · high | Built on `feat/faster-uploads`, not merged |
| U7 | Web: send the file when it is picked, and show uploads everywhere | plan.md § 4 | A Playwright test picks a file, opens another page while it is being sent, and finds the track published; a progress indicator shows on every page (since D-095: a ring on the "Upload" menu entry when the uploads change), and "Publish when ready" is ticked by default. |  |  | claude-opus-5-5 · high | Verified with local Chromium and the Docker stack on `feat/faster-uploads` (D-077) |
| U8 | Upload in parts | plan.md § 4 | The API starts a multipart upload, signs parts, lists the parts that arrived and completes it; a test that stops after some parts sends only the missing ones; SeaweedFS and the one-PUT flow still pass. |  |  | claude-opus-5-5 · high | Verified with local Postgres and SeaweedFS in Docker on `feat/faster-uploads` (D-076) |
| U9 | Web: resume after the browser was closed | plan.md § 4 | A Playwright test closes the page halfway, opens Watify again, and the same track finishes without picking the file again; the stored copy is deleted afterwards and at log out. |  |  | claude-opus-5-5 · high | Verified with local Chromium and the Docker stack on `feat/faster-uploads` (D-078) |
| U10 | Trial: Background Fetch in Chrome and Edge | plan.md § 4 | A note in `docs/spikes/` says, with the test page and browser versions used, whether a presigned PUT to another origin finishes after the tab is closed. |  |  | claude-sonnet-5-5 · medium |  |

## Order

U1, U4 and U5 first. U6 and U7 then give users the visible change. U8 and U9 add resuming. U3 can land any time after U2. U10 is optional.

## Notes for the workers

- **U4:** a new column, so the migration must work with the previous release. The worker publishes in the transaction that makes the track ready.
- **U5:** a PUT becomes visible only when complete, so finding the object means all bytes arrived. On Fly, a job due within 10 minutes keeps the worker running; weigh that cost when choosing between a delayed job and a check in the API.
- **U6:** today each retry after the 15-minute link expired creates a new draft, and each draft counts towards the 20 uploads a day.
- **U7:** send the cover and the audio at the same time. Warn before closing while bytes are still being sent. A file picked and then abandoned must not leave a track behind.
- **U9:** the copy of the file takes up to 200 MB of browser storage. Fall back to a plain upload when the browser refuses it.
