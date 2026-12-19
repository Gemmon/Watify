# D-097. A playlist's cover is made of its first three tracks' covers

- Status: accepted
- Date: 2026-12-19
- Decided by: the owner
- Log: [decisions log](../decisions-log.md)

## Context

A playlist's cover is a front sheet with two more behind it (D-065, D-089). All three were drawn from the playlist's id, so the cover said nothing about the music in it. FR-068 asks for a cover built from the covers of the first tracks, and the owner asked for it in #170.

## Decision

- The front sheet is the first track's cover. The strips of the two sheets behind it show parts of the second and the third track's covers.
- A track without a picture gives the art generated from its own id. Sheets without a track, and the whole cover of an empty playlist, stay drawn from the playlist's id.
- The API answers every playlist with `covers`: its first three tracks by position that the caller may see, each with the id, the presigned cover URLs and the cover's version. One query serves a whole page of playlists. The clients draw the sheets; no picture is made or stored.
- It holds for both clients. This amends D-065 and D-089, where the cover comes from the playlist's id.

## Reason

The cover shows what is in the playlist and follows its order by itself. Drawing it in the client needs no job, no storage and no clean-up when a track changes, is hidden or is deleted.

## Alternatives considered

- **A picture made by the worker:** has to be made again after every change of order, cover or visibility, and one picture cannot fit callers who may see different tracks.
- **The clients read each playlist's tracks:** one more request per playlist in the library and the side menu.
- **A grid of four covers:** loses the sheets that tell a playlist from a track.

## Consequences

- Two people can see different covers on one playlist, when one of them may not see a track.
- `covers` is optional in the schema, so a client also works with an API that does not send it yet.
