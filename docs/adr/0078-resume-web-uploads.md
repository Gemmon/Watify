# D-078. Resume a submitted web upload after reopening

- Status: accepted
- Date: 2026-12-16
- Decided by: implementation choice for local delivery, for owner review
- Log: [decisions log](../decisions-log.md)

## Decision

When IndexedDB and Web Locks are available, the web app stores the selected audio file (up to 200 MiB) with the server draft ID and the signed-in owner's ID. After Upload is pressed it also checkpoints the submitted details and optional cover. Another tab must acquire the draft's exclusive Web Lock before it can read and act on the checkpoint. Reopening as the same owner sends the parts returned as missing by the server.

A recovered draft without submitted details is discarded. When the draft expires, is gone, or has already finished, the app removes the local copy and shows the outcome. It removes the copy after successful completion or explicit logout. If browser storage cannot save the audio, the app starts a single-PUT upload for the current browser session. A transient transfer failure can be retried on the same draft.

## Reason

The browser cannot continue an in-flight transfer after closing the page. A stored copy and the server's received-parts list let the user resume without selecting the file again. A lock keeps open tabs from transferring the same draft concurrently.

## Alternatives considered

Asking the user to select the file again breaks the resume workflow. Continuing without an owner-scoped checkpoint risks showing a previous user's file. Background Fetch would depend on browser support and is outside this change.

## Sources

- [D-082](0082-uploads-finish-without-the-page.md)
- [D-076](0076-multipart-uploads.md)
- [D-077](0077-web-upload-manager.md)
