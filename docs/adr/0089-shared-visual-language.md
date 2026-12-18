# D-089. One visual language for the web and Android

- Status: accepted
- Date: 2026-12-18
- Decided by: the owner, on the audit of #144
- Log: [decisions log](../decisions-log.md)

## Context

The web took its look from WatSound (D-065) and the Android app started from WatSound's app (D-068). Both then changed apart: seven colour roles differed, three of them below WCAG AA in the light theme, M3 `primary` meant the opposite of the web's `primary`, and playlists had covers and lock or link icons only on the web. [The audit](../design/android-web-audit.md) lists every difference.

## Decision

- **Tokens:** the web's `index.css` is the source, [tokens.md](../design/tokens.md) lists the shared values, and Android follows it. M3 `primary` is the web's `primary` (accent text, and what Material draws with it); the fill of buttons is a separate `action` / `onAction`. No Dynamic Color.
- **Playlist cover:** both clients draw the generated cover of the playlist's id with two sheets behind it, also for an empty playlist. The library on Android is rows with a 56 dp cover, not tiles.
- **Visibility:** a lock for private and a link for link only, with a name for screen readers. "Removed" stays text.
- **Drawer:** it lists the 8 newest playlists, as the web's side menu does (rule M4 of the [contract](../mobile/android-contract.md)). The repository tells when a playlist was created, changed or deleted.
- **Tracks:** the track in the player has a dark veil with moving bars, or a play sign when paused. A row shows the genre and tempo in place of the date. The playlist page has one round button that plays and pauses.
- **Kept apart:** a tap on an Android row plays, Home has carousels, ⋮ opens a Material menu, the theme choice stays in the drawer, and the history does not mark the playing track. The audit gives each reason.

This amends D-065 (its tokens now hold for both clients), D-068 (the app no longer keeps WatSound's own look) and D-087 (playlists are in the drawer, and the levels are icons).

## Reason

People use both clients and should know a playlist, a private one, or the track that plays by the same sign. One list of values makes a difference a decision, not an accident, and the web's values already pass WCAG AA. Platform conventions stay where copying the web would work worse on a phone.

## Alternatives considered

- **Tokens generated from one file:** a build step for about twenty values that rarely change.
- **`#ffae1f` as M3 `primary`:** Material's text buttons, radios and sliders would have 1.85:1 on white.
- **Tiles in the library, as on the web:** long titles and large font need the width of a row.
- **A shared store of playlists for the drawer and the library:** more state to keep right than one signal and a second read.

## Consequences

- A change of a token starts in `index.css` and is copied to `tokens.md` and `ui/theme`.
- The drawer reads `GET /me/playlists` at sign-in, after changes and whenever it opens.
- Left for the web or for issues of their own: the rows marked "web, later" in the audit.
