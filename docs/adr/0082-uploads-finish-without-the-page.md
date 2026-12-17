# D-082. Uploads finish and publish without the page

- Status: accepted
- Date: 2026-12-16
- Decided by: the user (2026-12-16)
- Log: [decisions log](../decisions-log.md)

## Context

After the file has arrived, the page must still call `complete`, and later the user must come back to publish. Leaving before `complete` loses the upload: the draft is deleted after 24 hours.

## Decision

- An upload can carry "publish when ready", on by default in the clients. The worker then publishes the track when it becomes ready. Without it, nothing changes: the owner publishes.
- Once all bytes have arrived, the server finishes the upload by itself; the client's `complete` only makes it sooner.
- The web sends the file as soon as it is picked, outside the upload page. A transfer cut off by closing the browser resumes when Watify is opened again.
- A track held, rejected or failed is never published this way, and neither is one whose owner may no longer upload.

## Reason

The user wants to press Upload and leave. A browser cannot send bytes after its page is closed, so the design makes everything after the last byte independent of the page, and makes the rest resumable.

## Alternatives considered

- **Keep the manual publish only:** the user has to come back for every track.
- **Background Fetch only:** Chromium browsers only, and cross-origin PUTs are unconfirmed; tried separately (U10).
- **Upload through our API:** does not help a closed page, and breaks D-017.

## Consequences

- Needs a migration, API changes and a change of rule U9 in the Android behaviour contract.
- Until the split's issues land, the current behaviour stays.

## Sources

- D-017, D-037, D-051
- [Issue split](../plan/uploads-split.md)
- [Background Fetch](https://developer.chrome.com/blog/background-fetch), [browser support](https://openpwa.net/compatibility/background-fetch/)
