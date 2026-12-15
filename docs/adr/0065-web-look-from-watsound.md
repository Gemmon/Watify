# D-065. The web client takes its look from WatSound

- Status: accepted
- Date: 2026-12-13
- Decided by: the user asked for it (2026-12-13) on the main agent's recommendation; accepted with the review of pull request #123 (Gemmon, 2026-12-13)
- Log: [decisions log](../decisions-log.md)

## Context

The web client works but has no look of its own: system font, one indigo accent, grey squares where a track has no cover. WatSound, a sibling project of a team member, has a worked-out one: violet-tinted neutrals, one amber accent, two typefaces, and covers drawn as sound waves. WatSound also has a side menu where Watify has a row of text links that does not fit on a phone. Both apps use React 19 and Tailwind 4, and Watify already keeps its colours in CSS variables, so the look can move without its code structure.

Copied as it is, the palette would miss WCAG 2.2 AA, the target of NFR-032. Measured on WatSound's values: amber `#ffae1f` as text on the light background 1.7:1, secondary text `#736d96` 4.45:1 (light) and 3.8:1 (dark), the focus ring 2.1:1, field edges 1.4:1.

## Decision

- **Colours.** The palette lives as tokens in `web/src/index.css`, light and dark. Amber is two tokens: `primary` for text, lines and focus rings (`#9c5402` light, `#ffc24d` dark) and `action` for button fills (`#ffae1f` under `#131224`). `action` is never a text colour. `input` edges form fields (at least 3:1), `border` only divides, `surface` is the fill of panels, lists and fields.
- **Contrast.** Every text token keeps at least 4.5:1 on `background`, `surface` and `muted` in both themes; the lowest is `primary` on `muted` in light, 4.8:1.
- **Type.** Bricolage Grotesque for headings, Figtree for the rest, served from our own origin through `@fontsource-variable` packages (both OFL-1.1). No request goes to a font service.
- **Components.** Buttons are pills; `Input`, `Select` and `Textarea` in `web/src/components/ui/` share one class, so no screen repeats the field styles.
- **Covers.** An uploaded cover always wins. A track without one gets sound waves in colours computed from its id, in the browser; nothing is stored.
- **Logo.** The W of the first Watify logo, its last stroke ending in the point that WatSound's sound waves leave; the user picked it from four variants (2026-12-14). It is drawn in `SideMenu.tsx` and in `web/public/favicon.svg`: change both together.
- **Track lists.** The row opens the track, the button on the cover plays. On the row playing from the same list that button pauses. The liked tracks page uses the same list.
- **Track page.** One panel over the blurred cover holds the title, the facts, play next to the waveform and the actions; the playlist choice opens in a dialog and the comments have a panel of their own. Buttons on this page are icons only, as the user asked (2026-12-14): each keeps an accessible name and a tooltip through `web/src/components/ui/icon-button.tsx`, and a button that is on is filled in as well as coloured. Buttons inside dialogs keep their words.
- **Playlists.** Tiles with covers in the library and on profiles, and the same top panel as a track on the playlist's page, with "Play all". A playlist's cover is a track's cover with two more sheets behind it. The API has no playlist image, so the art comes from the playlist's id; `PlaylistCover.tsx` takes an image address for when it does.
- **Home.** A visitor gets a short welcome with the two ways in, then the new tracks; a signed-in listener goes straight to the shelves. Links that only repeated the menu are gone.
- **Profiles and empty lists.** A profile opens with the same top panel. An empty list says what belongs there and, where the reader can fill it, links to the way (`EmptyState.tsx`).
- **Layout.** The header becomes a side menu with icons and the account, and from the `md` width the cover of the track in the player at its foot; on a phone a button in a bar that stays at the top opens it. A quick search sits above every page except the search page, which has its own field with filters; it stays in view on wider screens and scrolls away on a phone. Scroll padding in `index.css` keeps a focused element out from under these bars and the player (WCAG 2.2, 2.4.11).
- **Player.** It stays a bar at the bottom of the page, with the waveform, as the user asked; WatSound has it inside the side menu. Only its controls are redrawn: icons, the cover, and a visible state for shuffle and repeat. On a phone the volume slider is hidden and mute stays.
- **Light.** While a track is in the player, a soft light in the hue of its cover runs around the page, as the user drew it (2026-12-14): high and round at the sides, low waves along the player, and a peak over the playhead, which also follows a drag. It fades upwards and has no outline. The player's waveform ends where the light on the right begins. It moves with the loudness of the music, read from the waveform's peaks and not from the audio: Web Audio would mute a stream served without CORS headers. It stands still while paused and under reduced motion. Only the hue comes from the cover: the generated cover's own, or the one most of the colour in an uploaded picture has, read in the browser (`web/src/lib/cover-hue.ts`); a grey or unreadable cover gives amber. The tall sides stay in the free space beside the content; where that is under 96 px (a window under about 1330 px) there are none, as the user asked, and the waves and the peak remain. The lowest 76 px lie over the page, because the cards would hide the peak; text passing under the light there is harder to read, so the page ends with enough space to scroll it clear.
- **Player bar.** From the `md` width the title and the time stand to the left of the waveform and the controls, next to the cover at the foot of the side menu; on a phone all three stay above them.
- **Personalisation.** The settings page opens with the theme and the strength of the light (off, low, medium, high; medium by default), as the user asked (2026-12-14). The page is open without an account for this section; the light's choice is kept in `localStorage` (`watify.lights`). Off removes the light and its work. A third choice, off by default, lets the upper edge of the player wave with the music and bulge under the playhead (`watify.wave`); it works with and without the light, and the player's controls stay still.
- **Legal links.** In a footer at the end of every page, in reach without an account.
- **Theme.** Light, dark or system, system by default. The choice is kept in `localStorage` (`watify.theme`) and never sent to the API. `web/public/theme-init.js` sets it before the first paint.
- **Not taken.** WatSound's Polish copy, star ratings and queue panel: they are content and features, not look.

## Reason

It gives Watify a recognisable look at the cost of one stylesheet, a new layout and a few shared components, with no backend or API change. The generated covers solve a real gap, since the cover is optional on upload. Splitting amber in two keeps the bright colour where it works and readable text everywhere else.

## Alternatives considered

- **Keep the current look:** no work, but nothing tells Watify apart and coverless lists stay grey.
- **Copy WatSound one to one:** fails NFR-032 in the places measured above.
- **The player inside the side menu, as in WatSound:** at 240 px the waveform is too narrow to seek in.
- **One amber for both text and fills:** dark enough to read, it turns buttons brown; bright enough for buttons, it cannot be read as text.
- **Fonts from Google Fonts:** sends every visitor's IP address to a third party.

## Consequences

- Two more runtime packages, font files only; the browser loads just the character sets a page uses.
- A new colour goes into `index.css` as a token and is checked for contrast on all three backgrounds.
- The theme rule lives twice, in `theme-init.js` and `web/src/lib/theme.ts`: change both together.
- A new main screen gets its link in `web/src/components/SideMenu.tsx`.
- Accessible names, landmarks and test ids that the Playwright tests use stay as they were.

## Sources

- WatSound web client: <https://github.com/JJaneq/watsound>, `frontend/src/index.css`, `frontend/src/components/Cover.tsx`
- [NFR-032](../requirements/non-functional.md)
- <https://www.w3.org/TR/WCAG22/#contrast-minimum>, <https://www.w3.org/TR/WCAG22/#non-text-contrast>
- <https://fontsource.org/fonts/bricolage-grotesque>, <https://fontsource.org/fonts/figtree>
