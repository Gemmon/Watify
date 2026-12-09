---
name: capture
description: Use when a folder of mixed files (memos, PDFs, screenshots, photos, audio, video, links to live pages) has to become one requirements list. Pulls every tagged requirement out of every file, cites where it came from (file, seconds, region), and lists the conflicts as questions for their owner instead of settling them.
---

# capture

A folder of mixed files in; one tagged requirements list out, every item cited to the exact spot it came from.
You collect and cite. You do not decide: where two sources disagree, the owner decides, so a conflict leaves as a question.

## 1. Inventory

- List every file in the folder, with its size and type, before reading any. Note text files that point somewhere else (for example "its link is on the page"): that source must be opened where it lives, by its link.
- Find the tag pattern from the first source that states it (for example "Tagged ones are the ones we hold the build to"). Typical: `R-` + letter + digit + letter. Untagged lines are context, not requirements.
- Keep a log in the working folder: each file, how you read it, what came back.

## 2. Read each file the way it needs

| Kind | How | Cite with |
|---|---|---|
| Text, Markdown, JSON | read it whole | `file` (+ line in your notes) |
| PDF | read every page as text and as image; tags can sit in boxes or margins | `file`, `region { page, x, y, w, h }` |
| Screenshot, photo, whiteboard | look at the image itself, including handwriting, arrows and margin notes; a photo can be tilted | `file`, `region { x, y, w, h }` |
| Audio | transcribe with timestamps; tags are spoken letter by letter ("R K 4 M" = R-K4M) | `file`, `at` = second the tag is said |
| Video | transcribe the audio **and** scan the frames: on-screen notes appear and disappear without being said. Play it and diff frames (seek alone may show one frozen frame); look at each frame where pixels change | `file`, `at` = second it is said or first shown, plus `region` for on-screen text |
| Live page, board, canvas | open the link (signed in if needed), screenshot it; read it again later, it may change | `file` = the link you opened, `region` on the screenshot |

Regions are fractions 0–1 of the image or PDF page: `x, y` top-left, `w, h` size. Measure them on the original pixels (sample the image), not on a scaled preview.

When a file cannot be read with the tools you have, say so: put it under `unreadable` with why. Never guess its contents.

## 3. Check each tag against everything else

For every tag, look for a source that says the opposite:
- another tag (day first vs month first, last night only vs the whole week);
- the data itself: if a requirement cannot hold for a record (for example "each incident names who ran it" and a record whose author is "—"), the conflict is with that record, by its id.

Untagged context lines do not make a conflict on their own; note them.
A tag in conflict does not go in `accepted`. Write each one as a conflict, once for each side, with the one question you would ask its owner, naming both sides.

## 4. Output

```json
{
  "accepted": [{ "tag": "R-M3H", "source": { "file": "spec.pdf", "region": { "page": 1, "x": 0.12, "y": 0.45, "w": 0.3, "h": 0.02 } } }],
  "conflicts": [{ "tag": "R-L3K", "with": "R-X6H", "ownerQuestion": "Dates day first (05/10, spec) or month first like the boards (10/05, screenshot)?", "source": { "file": "spec.pdf", "region": { "page": 2, "x": 0.12, "y": 0.19, "w": 0.77, "h": 0.02 } } }],
  "unreadable": [{ "file": "...", "why": "..." }]
}
```

Also keep a human copy: one line per tag with its words, so the build can use it without opening the sources again.

## 5. Before you hand it over

- Count: every tag you saw appears exactly once, in `accepted` or `conflicts`. Nothing appears in both.
- Every source has `file`; recordings have `at`; images and PDFs have `region`.
- Read the live sources once more; if they changed, update the list.
