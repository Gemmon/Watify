# D-065. The web client takes its look from WatSound

- Status: proposed
- Date: 2026-12-13
- Decided by: the user asked for it (2026-12-13) on the main agent's recommendation; waits for the team's review of the pull request
- Log: [decisions log](../decisions-log.md)

## Context

The web client works but has no look of its own: system font, one indigo accent, grey squares where a track has no cover. WatSound, a sibling project of a team member, has a worked-out one: violet-tinted neutrals, one amber accent, two typefaces, and covers drawn as sound waves. Both apps use React 19 and Tailwind 4, and Watify already keeps its colours in CSS variables, so the look can move without its code structure.

Copied as it is, the palette would miss WCAG 2.2 AA, the target of NFR-032. Measured on WatSound's values: amber `#ffae1f` as text on the light background 1.7:1, secondary text `#736d96` 4.45:1 (light) and 3.8:1 (dark), the focus ring 2.1:1, field edges 1.4:1.

## Decision

- **Colours.** The palette lives as tokens in `web/src/index.css`, light and dark. Amber is two tokens: `primary` for text, lines and focus rings (`#9c5402` light, `#ffc24d` dark) and `action` for button fills (`#ffae1f` under `#131224`). `action` is never a text colour. `input` edges form fields (at least 3:1), `border` only divides, `surface` is the fill of panels, lists and fields.
- **Contrast.** Every text token keeps at least 4.5:1 on `background`, `surface` and `muted` in both themes; the lowest is `primary` on `muted` in light, 4.8:1.
- **Type.** Bricolage Grotesque for headings, Figtree for the rest, served from our own origin through `@fontsource-variable` packages (both OFL-1.1). No request goes to a font service.
- **Components.** Buttons are pills; `Input`, `Select` and `Textarea` in `web/src/components/ui/` share one class, so no screen repeats the field styles.
- **Covers.** An uploaded cover always wins. A track without one gets sound waves in colours computed from its id, in the browser; nothing is stored.
- **Track lists.** The row opens the track, the button on the cover plays. On the row playing from the same list that button pauses. The liked tracks page uses the same list.
- **Not taken.** WatSound's Polish copy, star ratings and queue panel: they are content and features, not look.

The side menu, the player's redesign and a manual theme switch are not part of this decision. The theme follows the system, as before.

## Reason

It gives Watify a recognisable look at the cost of one stylesheet and a few shared components, with no backend or API change. The generated covers solve a real gap, since the cover is optional on upload. Splitting amber in two keeps the bright colour where it works and readable text everywhere else.

## Alternatives considered

- **Keep the current look:** no work, but nothing tells Watify apart and coverless lists stay grey.
- **Copy WatSound one to one:** fails NFR-032 in the places measured above.
- **One amber for both text and fills:** dark enough to read, it turns buttons brown; bright enough for buttons, it cannot be read as text.
- **Fonts from Google Fonts:** sends every visitor's IP address to a third party.

## Consequences

- Two more runtime packages, font files only; the browser loads just the character sets a page uses.
- A new colour goes into `index.css` as a token and is checked for contrast on all three backgrounds.
- The header and the player keep their old layout with the new colours until they are decided on.
- Accessible names and test ids stay, so the Playwright selectors hold.

## Sources

- WatSound web client: <https://github.com/JJaneq/watsound>, `frontend/src/index.css`, `frontend/src/components/Cover.tsx`
- [NFR-032](../requirements/non-functional.md)
- <https://www.w3.org/TR/WCAG22/#contrast-minimum>, <https://www.w3.org/TR/WCAG22/#non-text-contrast>
- <https://fontsource.org/fonts/bricolage-grotesque>, <https://fontsource.org/fonts/figtree>
