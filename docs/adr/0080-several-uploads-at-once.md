# D-080. Several songs at once in the web upload

- Status: accepted
- Date: 2026-12-16
- Decided by: the owner (scope, shared details, quota shown and kept at 20, web only); the rest is an implementation choice, for owner review
- Log: [decisions log](../decisions-log.md)

## Decision

- **One batch, one row per file.** Each file has its own title, taken from the file name. Description, tags, visibility, "Publish when ready" and one cover apply to all of them. Files can be added until Upload is pressed; the next batch starts after this one has ended.
- **At most two files are sent at once.** A file that waits has no draft, so it uses no quota and its link cannot expire. A slot is freed when its file is sent, fails, is refused or is cancelled, and one failed file does not hold up the others. Retry and coming back online queue the file again.
- **A cover is sent after its audio, in the same slot,** and the details are saved after the cover. This amends D-077, which sent the cover beside the audio.
- **`GET /me/upload-quota`** answers `limit`, `used`, `remaining` and `resets_at`, from the function that `POST /tracks` uses to refuse. `resets_at` is when a slot opens if the quota is full, otherwise when the count next drops, and null when nothing is used. The page refuses files beyond `remaining`; the server still decides, and a 429 during the batch refuses only that file.
- **Copies for resuming (D-078)** are kept only for files that are being sent, at most two, and only when the browser reports enough space. After a reload every saved upload is continued, two at a time. Files that had not started are lost with the page: it warns before closing, and lists them afterwards as not started, to be picked again.

## Reason

Uploading an album one file at a time means waiting for each form. Two transfers keep one slow file from blocking the rest without splitting the connection many ways. Showing the quota first avoids sending files that would be refused.

## Alternatives considered

- All files at once: every draft exists from the start, uses quota and has a link that expires while it waits.
- A cover beside the audio: a third and fourth transfer, against the limit of two.
- Copies of all waiting files: up to 20 files of 200 MB in browser storage.
- Details or a cover per file: a longer form; each track can be edited afterwards.

## Consequences

A page closed while the audio of a file with a cover is still being sent has not saved its details on the server. Its local copy has them, so it goes on when Watify is opened again; without a local copy the draft is deleted after 24 hours.

## Sources

- [Plan for #114](https://github.com/Gemmon/Watify/blob/plan/next-issues/docs/plan/next/114-multi-upload.md)
- [D-075](0075-edit-renew-and-discard-uploads.md), [D-077](0077-web-upload-manager.md), [D-078](0078-resume-web-uploads.md)
