# D-077. The web upload continues across routes

- Status: accepted
- Date: 2026-12-16
- Decided by: implementation choice for local delivery, for owner review
- Amended by: [D-095](0095-upload-state-on-the-menu-entry.md): no progress above the player; a change in the uploads rings the "Upload" menu entry
- Log: [decisions log](../decisions-log.md)

## Decision

Picking audio starts a draft with details pending and immediately starts sending the file. The app layout owns the transfer and shows its progress above the player. Upload confirms the form and defaults to publishing when ready. When there is a cover, the client reserves its link and sends it while the audio transfer continues, then releases the draft to the worker. After both are sent, the client asks the server to complete the upload.

Changing or removing the file, or navigating away before pressing Upload, cancels and discards the draft. Closing the page makes a best-effort discard request for an unsubmitted draft, with the 24-hour server cleanup as a backstop. The browser warns while bytes are being sent or the form is being saved. A signed-out session stops displaying and sending the previous user's uploads.

## Reason

The file can transfer while the uploader fills out the form. Keeping the transfer in the app layout lets the user navigate after pressing Upload. Keeping unsubmitted drafts pending prevents an accidental publish.

## Alternatives considered

Starting on form submission would spend the time the uploader takes to fill in the form without transferring audio. Putting the transfer in the upload route would interrupt it on navigation.

## Sources

- [D-082](0082-uploads-finish-without-the-page.md)
- [D-075](0075-edit-renew-and-discard-uploads.md)
