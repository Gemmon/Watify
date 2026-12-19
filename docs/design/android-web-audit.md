# Android and web, compared screen by screen

The audit for [#144](https://github.com/Gemmon/Watify/issues/144), made on 2026-12-18 at `dae84d4`. The values both clients share are in [tokens.md](tokens.md).

**Status: approved by the owner on 2026-12-18, every disputed row as proposed, and applied with [D-089](../adr/0089-shared-visual-language.md).** The "Android" column and its line numbers describe the app before the change.

**Status of the fixes: complete as of [PR #147](https://github.com/Gemmon/Watify/pull/147) (2026-12-18); the rows left for later followed in #160 and #161.**

How to read it:

- **Decision**: `kept` is a difference that stays, with the reason. `fixed` was a difference that this issue removed on Android, in [#147](https://github.com/Gemmon/Watify/pull/147), unless the row names a later change. `fixed (web)` was removed in the web client instead. `web, later` needs a change in the web client (point 3 of #144) or a separate issue.
- **Priority**: P1 is named in "Done when" of #144 or fails WCAG AA; P2 is a visible difference on the main screens; P3 is a detail.
- **Disputed** rows (marked ⚖) could reasonably go the other way; the owner decided.
- Paths: web is under `web/src/`, Android under `android/app/src/main/java/app/watify/ui/`.

## Shared elements

| ID | Element | Web | Android | Decision | Reason | Priority |
|---|---|---|---|---|---|---|
| S1 | Colour values | `index.css` (tokens) | `theme/Theme.kt:28-104` | fixed (#147) | Seven roles differ; three fail WCAG AA in the light theme: muted text 4.45:1 on the background, text buttons 3.33:1 and field edges 1.4:1 on a surface ([tokens.md](tokens.md#colours)). | P1 |
| S2 ⚖ | Colour names | `--color-action` (fill), `--color-primary` (accent text) | M3 `primary` is the fill, `tertiary` the accent text | fixed (#147) | The same word means opposite things. Material draws sliders, radios, spinners and text buttons in `primary`, so making it #ffae1f would drop them to 1.85:1. M3 `primary` becomes web `primary`, and `action` gets its own name for filled buttons. | P1 |
| S3 | Playlist cover | `components/PlaylistCover.tsx:12-34` | none | fixed (#147) | Named in #144: two sheets over a generated cover, seeded by the playlist id. Since #170 the sheets are the covers of the first three tracks on both clients (D-097). | P1 |
| S4 | Playlist visibility | lock and link icons, `playlists/SidebarPlaylists.tsx` | text badges, `common/PlaylistComponents.kt:46-48`, `playlists/PlaylistScreen.kt:326`, `track/AddToPlaylistSheet.kt:109` | fixed (#147) | Named in #144. The icon needs a TalkBack description. "Removed" stays text: it is a status, not a visibility. | P1 |
| S5 | Playing marker in a row | dark veil, moving bars while it plays, play sign when paused; no frame, `components/TrackList.tsx:158-164` | 2 dp frame and a play sign in both states, `tracks/TrackListParts.kt:309-325` | fixed (#147) | The play sign while music plays says the opposite of what happens. The bars stand still when the system turns animations off. | P1 |
| S6 ⚖ | Tap on a track row | opens the track; the button on the cover plays, `TrackList.tsx:128-166` | plays; opens the player when it is the current one, `tracks/TrackListParts.kt:271-305` | kept | The convention of phone music apps, and one large target instead of two small ones. | – |
| S7 ⚖ | Second line of a track row | genre, style and tempo, `lib/tracks.ts:16-27`; plays, likes and length at the end, `components/TrackList.tsx:144-147` | uploader and date; length at the end, `tracks/TrackListParts.kt:203-267` | fixed (#147) | Genre and tempo are what Watify sorts music by, and the app already has both. Now: uploader, then genre and tempo in place of the date. Counts: see TR3. | P2 |
| S8 | Badge of a private track | not marked | text pill, `tracks/TrackListParts.kt:255` | fixed (#147) | The same lock icon as a private playlist (S4). | P3 |
| S9 | Edge of a track list | 1 px border, `TrackList.tsx:73` | none, `tracks/TrackListParts.kt:97` | fixed (#147) | Cards beside it have the border; the list does not. | P3 |
| S10 ⚖ | ⋮ menu: form | popover with radius 12 and a border, `components/ui/menu.tsx:106` | Material dropdown, `tracks/TrackListParts.kt:168-194` | kept | Platform convention, with focus and back handled by the system. | – |
| S11 | ⋮ menu: destructive entries | danger colour, `components/ui/menu.tsx:120` | only on the track screen, `track/TrackScreen.kt:404-426`; not in `RowMoreMenu` | fixed (#147) | "Delete" and "Block" look like any other entry in comments and on profiles. | P2 |
| S12 | Icon set | one line set, stroke 2, `components/icons.tsx:4-54` | partly filled Material icons: Browse a star, Report a warning triangle, Block a cross (`menu/AppMenu.kt:121-139`, `tracks/TrackListParts.kt:150`, `profile/ProfileScreen.kt:82-83`, `navigation/WatifyNavHost.kt:713-735`) | fixed (#147) | The same action has another sign on each client. List in [tokens.md](tokens.md#icons). | P2 |
| S13 | Generated and uploaded covers | `components/Cover.tsx` | `common/Cover.kt:49-72`, `common/TrackCover.kt:98-129` | kept | The same algorithm and colours already. | – |
| S14 | Buttons | pill, `components/ui/button.tsx:6-18` | pill, Material | fixed (#147) | Shape matches; the light fill is #d17600 instead of #ffae1f (part of S1). | P1 |
| S15 | Fields | radius 12, border `input`, `components/ui/field-class.ts:2` | Material outlined, radius 6 | fixed (#147) | The edge colour is the AA part (S1). Radius 12 comes with the shapes. The floating label stays: platform convention. | P2 |
| S16 | Confirm a deletion | filled danger button, `upload/TrackManage.tsx:142` | red text button, `common/Components.kt:120` | kept | The Material dialog puts text buttons at the bottom; the danger colour is there. | – |
| S20 | The web's delete button in the dark theme | white on `#f87171`, 2.77:1, `upload/TrackManage.tsx:142` | – | fixed (web) | Failed WCAG AA. The text on the fill is now `danger-foreground`, `#131224` in the dark theme: 6.66:1. | – |
| S17 | Empty state | icon, dashed frame, text, action, `components/EmptyState.tsx:14-21` | text and button, `common/Components.kt:143` | fixed (#147) | Seen by every new user in the library, likes and history. The icon is enough; on a whole phone screen the dashed frame would frame the screen. | P3 |
| S18 | Heart when liked | `primary`, `components/TrackActions.tsx:82-95` | rose, `social/LikeButton.kt:57-58` | fixed (#147) | The only colour outside the palette. The filled heart still carries the state. | P2 |
| S19 | Page width, top search box, footer, skip link | `routes/__root.tsx` | none | kept | They belong to a browser window; Android has a top bar and the search entry. | – |

## Drawer (web side menu)

| ID | Element | Web | Android | Decision | Reason | Priority |
|---|---|---|---|---|---|---|
| D1 | Newest playlists | up to 8, newest first, mini cover 28 px, icon, "All playlists (N)", `playlists/SidebarPlaylists.tsx` | none, `menu/AppMenu.kt:120-157` | fixed (#147) | Named in #144. Rows are 48 dp high instead of the web's 44 px. | P1 |
| D2 ⚖ | Loading and error there | the section is not shown | – | fixed (#147) | Now: nothing while loading for the first time, the old list during a refresh, and a short row with "Try again" after an error. | P1 |
| D3 | Colours of the items | tokens, `components/SideMenu.tsx:13-18` | hard-coded, icons Ink400 and Ink500 at 3.03:1 and 3.47:1, `menu/AppMenu.kt:183-190` | fixed (#147) | Changed to tokens; the selected item already looks the same. | P2 |
| D4 | Entry names | "Liked tracks", "Create account" | "Likes", "Sign up" | fixed (#147) | One name for one place. The title of the likes screen changes too. | P3 |
| D5 ⚖ | Theme choice | in the settings, `account/Personalisation.tsx:31` | in the drawer, `menu/AppMenu.kt:292` | kept | Guests reach it without a settings entry in their drawer, and moving it changes where people look for it. | – |
| D6 | "New playlist" entry | form in the library | entry in the drawer | kept | A shortcut where the web has an inline form. | – |
| D7 | Profile entry | picture and name | initial, name under the logo, `menu/AppMenu.kt:211` | fixed (#161) | The session keeps the link of the picture now. The entry shows the picture, "My profile" and the name; the name under the logo is gone. | – |
| D8 | Where the menu is | every page | main screens only | kept | D-070. | – |
| D9 | Cover of the current track at the bottom | `components/SideMenu.tsx:214-233` | mini player | kept | The web hides it on a phone as well. | – |

## Screens

| ID | Screen | Web | Android | Decision | Reason | Priority |
|---|---|---|---|---|---|---|
| H1 ⚖ | Home: shelves | vertical lists, `components/Shelf.tsx:23-48` | carousels of 148 dp cards, `home/HomeScreen.kt:176-255` | kept | Four lists of 20 rows make a very long phone screen; a carousel shows every shelf at once. | – |
| H2 | Home: marker on a card | – | frame, `home/HomeScreen.kt:231` | fixed (#147) | The same veil and bars as in a row (S5). | P2 |
| H3 | Home: welcome for guests | large panel with the logo's waves, `routes/index.tsx:42-78` | plain card, `home/HomeScreen.kt:161` | fixed (#147) | First screen a guest sees: radius 24 and the waves. | P3 |
| H4 | Home, browse: choice chips | pills, `routes/browse.tsx:16-17` | Material chips, radius 8, `browse/Browse.kt:219-236`, `home/HomeScreen.kt:259` | fixed (#147) | Colours of the selected chip match; the shape does not. | P3 |
| B1 | Browse: chip rows | wrap to more lines | scroll sideways | kept | All genres wrapped would push the tracks off a phone screen. | – |
| B2 | Search: active filters | removable chips and "Clear all", `components/SearchForm.tsx:126-274` | number on the button, `search/SearchScreen.kt:80-249` | fixed (#161) | Removing a chip, or "Clear all", searches again at once, as on the web. | – |
| B3 | Search: sort order | next to the filters | inside the filter card | kept | Saves a row on a phone. | – |
| PL1 | Library: form of the list | tiles, 2 columns on a phone, `components/PlaylistGrid.tsx:13-71` | text cards, `common/PlaylistComponents.kt:23-58` | fixed (#147) | Covers are named in #144. ⚖ Now rows with a 56 dp cover, not tiles: long titles and large font need the width, and the drawer and "Add to playlist" use the same row. | P1 |
| PL2 | Library: "Liked tracks" tile | first tile | drawer entry only | kept | Likes are one tap away in the drawer. | – |
| PL3 | Library: link-only playlists have no icon | `components/PlaylistGrid.tsx` shows private only | shows both | fixed (web) | The library now shows the link icon, as the web's own sidebar does. | – |
| PL4 | Playlist page: cover | 160 px, `routes/playlists.$playlistId.tsx:127-225` | none, `playlists/PlaylistScreen.kt:303-345` | fixed (#147) | Named in #144. Beside the title, above it when the font is large. Also for an empty playlist. | P1 |
| PL5 | Playlist page: backdrop | blurred cover | gradient in the colour of the playing track, `playlists/PlaylistScreen.kt:295` | kept | D-087. | – |
| PL6 | Playlist page: tracks | one list | a separate card per track with a number, `playlists/PlaylistScreen.kt:422-485` | fixed (#147) | Every other list in the app is one panel with dividers. The numbers stay: the order matters here. | P2 |
| PL7 | Playlist page: drag handle | none: the whole row is dragged, with ⋮ entries for the same move, `components/TrackList.tsx:98-116` | a handle drawn as the "menu" icon, `playlists/PlaylistScreen.kt:260` | fixed (#147) | The handle stays (on a phone a drag on the row scrolls), but not with the sign that opens the drawer. | P2 |
| PL8 ⚖ | Playlist page: play | round 56 px button that also pauses | "Play" pill, `playlists/PlaylistScreen.kt:328-334` | fixed (#147) | Two filled pills ("Play", "Add tracks") compete now. Round button that plays and pauses; "Add tracks" becomes outlined. | P2 |
| PL9 | Playlist settings | dialog with bordered choices, `playlists/PlaylistSettings.tsx:76-133` | form inside the list, plain radio rows, `playlists/PlaylistScreen.kt:399`, `common/PlaylistVisibilityUi.kt:23-75` | fixed (#147) | Only the bordered choices with radius 12. The form stays where it is: moving it changes the flow. | P3 |
| PL10 | Sharing | "Copy link" | system share sheet, `playlists/PlaylistScreen.kt:337-342` | kept | Platform convention; the sheet has "Copy" too. | – |
| PL11 | Delete a playlist | not on the web page | button | fixed (web) | The owner has a delete button on the playlist page, which asks first. | – |
| PL12 | "Add to playlist" | select in a dialog, `components/TrackActions.tsx:131-156` | bottom sheet, text rows, `track/AddToPlaylistSheet.kt:94-133` | fixed (#147) | The sheet stays (platform convention); its rows get the cover and icon of S3 and S4. | P2 |
| TR1 | Track: header | panel with the cover, `components/Hero.tsx:29-76` | full-screen player, `track/TrackScreen.kt:245` | kept | D-068 and D-086: on a phone the track page is the player. | – |
| TR2 | Track: backdrop | uploaded cover, blurred | always the generated one, `track/TrackScreen.kt:340-372` | fixed (#147) | With an uploaded cover the colours behind it do not match it. Needs API 31 for blur; older phones keep today's. | P3 |
| TR3 | Track: play and like counts | `components/TrackCounts.tsx` | `common/TrackCounts.kt`, in list rows and on the track screen | fixed (T5) | Added on `hotfix/Android-functionality`, after this audit: rule T5 of the contract. Android shortens with `k` and `M` in every language; the web uses the language's own short form. | – |
| TR4 | Track: details | pills under the title | rows in a card, `track/TrackScreen.kt:686-704` | kept | Rows read better at phone width and large font. | – |
| TR5 | Queue: text buttons | – | "Show played" at 3.33:1, `player/QueueSection.kt:163-169` | fixed (#147) | Solved by S2. | P1 |
| MP1 | Mini player | bar with waveform, `player/Player.tsx:94-225` | bar with a progress line, `player/MiniPlayer.kt:66-182` | kept | The whole player is one tap away. Cover size and radius match already. | – |
| MP2 | Mini player: hard-coded track colour | – | `player/MiniPlayer.kt:170`, `track/TrackScreen.kt:601` | fixed (#147) | Use the tokens. | P3 |
| L1 | Likes: play all | `routes/likes.tsx:30-58` | none, `tracks/LikesScreen.kt:42-57` | fixed (#161) | The round button of a playlist, for the loaded part of the list (Y6 of the contract). | – |
| L2 ⚖ | History: playing marker | shown, `routes/history.tsx:38-99` | dropped on purpose in #143, `history/HistoryScreen.kt:110-111` | fixed (web) | The same track can be in the history many times, and every row would light up. The web no longer marks it either. | – |
| U1 | Upload | one page, dashed drop area, `routes/upload.tsx:192-304` | file picker and cards, `upload/UploadScreen.kt:63-255` | kept | A phone has nothing to drop. | – |
| U2 | My uploads | `routes/uploads.tsx:150-201` | only uploads from this device, on the upload screen | fixed (#161) | A main screen of its own, next to Library in the menu (U10 of the contract). Details are edited on the track's screen. | – |
| G1 | Settings: sections | radius 16, border, padding 20, `account/sections.tsx:29-33` | the same, `settings/SettingsScreen.kt:64-301` | kept | Already match. | – |
| G2 | Settings: avatar without a picture | initial on `action`, `components/Avatar.tsx` | nothing, `settings/SettingsScreen.kt:145` | fixed (#147) | The drawer already draws the initial. | P3 |
| G3 | Settings: lights and wave | `account/Personalisation.tsx` | none | kept | Effects of the web page only. | – |
| G4 | Profile header | panel with a large avatar, `routes/users.$userId.tsx:43-75` | text, `profile/ProfileScreen.kt:170-201` | fixed (#161) | A panel in the user's colour. The picture shows on the own profile only: the API gives nobody else's, so others have the initial, as on the web. **Open decision:** the follower links measure 3.6:1 to 4.1:1 on the panel's colour in the light theme, below WCAG AA (4.5:1); left as they are for now. | – |

## Review with the two Android skills

Read in the code, not measured on a phone. R1 to R4 are fixed in #147.

Problems on screens this issue changes, fixed with them:

| ID | Problem | Where | Priority |
|---|---|---|---|
| R1 | The edit form and the "Add tracks" search of a playlist have no `imePadding`, so the keyboard can cover the field. The other screens with fields have it. | `playlists/PlaylistScreen.kt:135`, `:188` | P1 |
| R2 | `enableEdgeToEdge()` picks the system bar icons from the system theme, not from the theme chosen in the app: light theme on a dark system gives white icons on a white bar. | `app/watify/MainActivity.kt` (`onCreate`) | P2 |
| R3 | The 900 ms colour change of the playlist header is read during composition, so the header recomposes on every frame. Now it is read while drawing. | `playlists/PlaylistScreen.kt:295-318` | P2 |
| R4 | Lists have keys but no `contentType`. Added in the lists that changed here. | library, playlist page | P3 |

Not related to #144, only noted:

- Lists put the Scaffold padding on their parent, so they ended above the navigation bar instead of scrolling under it (10 screens). Fixed later with `common/ScreenPadding.kt`.
- `navigation/WatifyNavHost.kt:185` and `:619` read the whole player state, with the position, at the root of the navigation, so each position update can recompose it. Fixed in [#148](https://github.com/Gemmon/Watify/pull/148).
- `data/playlists/DefaultPlaylistsRepository.kt:3` imported a Compose function it did not use; removed.
- `docs/mobile/android-contract.md`: T5 (no counts, editing or deleting) and Y4 (public or private only) are older than #121, #122 and #115. Y4 is corrected with this issue, T5 only where #122 made it wrong.
