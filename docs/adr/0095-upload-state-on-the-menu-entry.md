# D-095. The web shows a change in the uploads on the "Upload" menu entry

- Status: accepted
- Date: 2026-12-18
- Decided by: the owner
- Log: [decisions log](../decisions-log.md)

## Context

Since U7 (D-077) a bar above the player showed the uploads on every page: progress while files were sent, then "Upload sent. View track status." and "My uploads". It stayed after a finished upload, over every page and every track played, and could not be dismissed (#158). A file the server turned down after it was sent was also announced as "Upload sent". What the bar showed is also on `/upload` (the form and the result) and on `/uploads` (My uploads).

## Decision

The bar goes away. When the uploads change, the "Upload" entry of the side menu gets a light ring for 10 seconds, then looks as before. A change is:

- a file starts to send;
- the batch is finished: every file sent is closed;
- something needs attention: an error, or a draft that is gone and needs the file again;
- a file is turned down: by the server after it was sent (too large, not audio), by the quota, or by the check after preparation.

Progress alone is not a change. A new change while the ring is on starts the 10 seconds again. A file refused as soon as it is picked does not count: the form shows it.

The ring is 2 px in `primary` at 40 % opacity, drawn as a shadow, so nothing moves. It fades in and out, without motion when the system asks for less. On a phone with the menu closed, the button that opens the menu has the ring instead. It is only a hint: it is not dismissed and blocks nothing.

A visually hidden polite live region says the same change in words: "Upload started", "Upload needs attention", "A file was turned down" (or how many), "Upload sent" (or how many). A file turned down is never "sent".

This amends D-077 ("shows its progress above the player") and U7's "a progress indicator shows on every page" in [the uploads split](../plan/uploads-split.md): progress is shown on `/upload` and `/uploads` only.

## Reason

The bar repeated what two pages already show, and covered every other page while doing it. A ring on the entry that leads to those pages tells that something changed and where to look, and goes away by itself.

## Alternatives considered

- **Keep the bar and let it close itself after a success, or with a close button (the issue's proposal):** still a second place for the same information, and one more thing to dismiss.
- **A toast:** covers content and needs its own place on a phone.
- **A dot or a number on the entry:** more visible than the owner wanted, and a number has to be kept right.

## Consequences

- Who is on another page sees no progress, only that a change happened. The numbers are one click away.
- The logic is in `web/src/upload/upload-signal.ts`; the store marks a file turned down after sending with `turnedDown`.
