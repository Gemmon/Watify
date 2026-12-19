# D-099. Track editing on the web is a right-hand panel, and "no style" is a correction

- Status: accepted
- Date: 2026-12-19
- Decided by: the owner, 2026-12-19 (#166)
- Log: [decisions log](../decisions-log.md)

## Context

On the web, "Edit details" in the track's "⋮" menu (D-088) opened the shared centred dialog, 448 px wide. It holds the cover, title, description, tags, visibility and the genre, style and BPM correction (D-055), so it was long, cramped and had to be scrolled. It closed only on Escape or Cancel. The owner found it narrow and ugly, and asked for a separate page or a panel that slides in from the right, which a click outside closes.

A correction is one `track_overrides` row, and a field set to null means "not corrected", so the effective style falls back to the analysis. An owner whose Pop track the analysis called "K-pop" could not remove the style: clearing the field brought "K-pop" back, and the only way out was to type some other style, real or not.

## Decision

- **Edit panel (web only).** Editing a track opens a panel anchored to the right edge, full height: the full width on a phone, about 36 rem from `sm` up. It has a header with a close button, a scrolling body (details, then the correction as its own section) and a footer that always shows Save and Cancel. It is still a native modal `<dialog>`. A click on the backdrop, Escape, × or Cancel closes it. When the details have been changed, it first asks "Discard changes?". The other dialogs keep their look. The Android edit sheet is unchanged.
- **"No style" correction.** `track_overrides.style_cleared` (boolean, default false) says the track has no style: the effective style is then null everywhere (track JSON, search document, search and browse filters, genre and style counts), and the analysis row stays as it was. `PUT /tracks/{id}/overrides` takes `no_style: true` to set it. A `style` string or `style: null` unsets it, and `no_style` with a style string answers 422. The track JSON's `overrides` reports `no_style`. On the web the style field offers the analysis's style, "No style", or the owner's own.

## Reason

A panel keeps the track page and the player in view, and it has room for every field without a new route or navigation guards. Staying on the native `<dialog>` keeps the focus trap, inert page and Escape handling the shared dialog already has. Closing on an outside click is what the owner asked for. The question before discarding keeps a stray click from losing the owner's edits. A separate flag, rather than a sentinel value in `style`, keeps "not corrected" and "no style" apart in the labelled data that D-055 keeps for a future classifier, and an older client that never sends `no_style` works as before.

## Alternatives considered

- **A separate edit page (`/tracks/{id}/edit`):** needs a route and a guard against leaving with unsaved changes, and it hides the track it edits.
- **A wider centred dialog:** still covers the page, and does not slide in from the side as the owner asked.
- **Closing on an outside click without asking:** simpler, but one stray click loses the changes.
- **An empty string in `style` meaning "no style":** today an empty style is a 422, and every reader would have to tell `''` from null.
- **Styles only from a fixed list:** not decided here, so the field still accepts the owner's own style.

## Consequences

- Migration 0021 adds the column and redefines `refresh_search_document`; it is expand only.
- During a rolling deploy, an older API that saves a style leaves `style_cleared` set until the new API saves it again.
- The Android app keeps working without the field, but cannot set "no style" until its correction screen learns it.
