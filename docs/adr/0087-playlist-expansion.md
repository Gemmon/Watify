# D-087. Playlists open by link, reorder by dragging, take their colour from the music

- Status: accepted
- Date: 2026-12-17
- Decided by: the owner (2026-12-17: knowing the link is enough, the colour is in scope, links open the Android app)
- Amends: [D-052](0052-playlists.md)
- Log: [decisions log](../decisions-log.md)

## Context

#115 asks for a third privacy level ("for sharing"), changing the order of songs, a link to
share, and optionally a playlist colour that follows the song. D-052 already offers
`POST /playlists/{id}/reorder`, but neither client had a way to use it, and playlists were
only `public` or `private`.

## Decision

- **Unlisted.** Playlists get a third visibility, `unlisted` (`PlaylistVisibility`; tracks
  keep `public` and `private`). Anyone who knows the playlist's id opens it and its tracks,
  `GET /playlists/{id}` and `GET /playlists/{id}/tracks`, and can report it. It is listed
  nowhere: not on the owner's profile or in `GET /users/{id}/playlists` (search has no
  playlists).
  `playlist_visible(..., by_link=True)` admits it only where one playlist is opened by id.
  Blocks, bans and moderator removal hide it as they hide a public one. Migration 0018
  widens the check constraint (expand only).
- **Reorder.** The owner drags rows on the web and on Android. On the web, "Move up" and
  "Move down" buttons on each row work from the keyboard and screen reader; on Android the
  row's menu has "Move up" and "Move down", which TalkBack reaches. Both use the existing
  reorder endpoint, update the list at once and read it again after an error. The web reorders once
  every page of the playlist is loaded.
- **Share.** The web copies the playlist page's address. Android shares the same address
  through the system share sheet. A private or removed playlist shows no share button; its
  owner makes it unlisted or public in the playlist's settings first.
- **Side menu.** The web's side menu lists the signed-in user's eight newest playlists, with
  a mark for link-only and private ones, and links the library when there are more. It
  shares the library's read of `GET /me/playlists`, so a change shows everywhere at once.
  Android keeps them in its Library tab: its bottom bar has no room for a list.
- **Open in the app.** Android handles `https://<web host>/playlists/<id>` (`watify.webUrl`,
  default `https://watify.pages.dev`) and opens the playlist screen, also while the app is
  running (`singleTask`).
- **Colour.** The playlist header follows its lead track: the one playing when it belongs to
  the playlist, else the first one. The web puts that track's blurred cover behind the
  header; Android tints the header with the track's cover palette colour. Both fade to the
  next track as the music moves on. Computed in the clients; no API change.

## Reason

The owner chose the link alone: playlist ids are random UUIDv7 (about 74 random bits), which
cannot be guessed, and a separate token would need a column, an endpoint and revocation for
little gain at this scale. Keeping `unlisted` out of track visibility keeps every track rule
as it was. Reorder buttons next to dragging keep the feature usable without a pointer.

## Alternatives considered

- A revocable share token in the link: safer if a link leaks, but more schema and UI; making
  the playlist private stops access as well.
- `unlisted` for tracks too: not asked for, and it touches every track query.
- A colour stored on the server: needs analysis or an API field; the cover is already in
  the client.

## Consequences

- A leaked link gives access until the owner makes the playlist private.
- Android verifies the link with `autoVerify`, which needs `/.well-known/assetlinks.json` on
  the web host with the release key's fingerprint. Until that exists, Android asks which
  app opens the link instead of opening Watify directly.
- Android adds `sh.calvin.reorderable` (Apache-2.0) for dragging rows.
- The web and Kotlin clients are regenerated from OpenAPI.

## Sources

- [Issue #115](https://github.com/Gemmon/Watify/issues/115) and the owner's answers on 2026-12-17.
