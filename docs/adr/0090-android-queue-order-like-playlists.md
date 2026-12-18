# D-090. The Android queue is reordered like a playlist

- Status: accepted
- Date: 2026-12-18
- Decided by: the owner
- Log: [decisions log](../decisions-log.md)

## Context

A playlist on Android is reordered with a drag handle, or with "Move up" and "Move down" in the row's ⋮ menu (D-087). The queue on the player screen still had three buttons on every upcoming row: up, down and remove (D-086). The same task worked in two ways.

## Decision

Every upcoming track in the queue has the playlist's drag handle and a ⋮ menu with "Move up", "Move down" and "Remove from queue". TalkBack gets the menu entries as actions of the row. The handle is there when more than one upcoming track is shown. What plays now and what has played cannot be moved or removed, as before.

This amends D-086: moving and removing no longer work as they did in the sheet.

## Reason

Someone who has ordered a playlist knows how to order the queue. Two buttons in place of three also leave more room for the title on a 360 dp screen.

## Alternatives considered

- **The buttons and the handle together:** four targets in a row, and still two ways.
- **Arrow buttons in playlists too:** a drag is faster over more than one place.
- **A queue that scrolls inside the player:** it would scroll by itself during a drag, but a list inside a scrolling screen catches the finger.

## Consequences

- The queue is part of the scrolling player screen, so it does not scroll by itself while a row is dragged, as a playlist does. A drag reaches the rows on the screen; "Move up" and "Move down" reach the rest.
