# D-066. Search filters fold away and show as chips

- Status: accepted
- Date: 2026-12-14
- Decided by: the user, on the main agent's proposal (#119)
- Log: [decisions log](../decisions-log.md)

## Context

The search page always showed every filter. On a phone they filled most of the screen and pushed the results below it.

## Decision

- The filters (genre, BPM range, key and scale) sit in a panel that is folded by default, on every screen size. The button that opens it says how many filters are at work.
- Active filters show as chips under the search field, folded or not. Removing one, or all with "Clear all", works at once.
- Changes in the panel wait for "Show results", which also folds it. Folding it any other way forgets the changes.
- The sort order sits outside the panel and works at once.
- The address stays the only state: links and the back button work as before. No API change.

## Reason

The results are what the page is for, so they come first. The chips keep a folded filter from being forgotten, and the explicit "Show results" avoids a request for every step of a slider.

## Alternatives considered

- **Folded on a phone only:** two behaviours to test and explain.
- **Every filter applies at once:** the results jump under the open panel while a range is still being set.
- **A full-screen dialog on a phone:** more code for four fields.

## Consequences

- A new filter goes into the panel and into `activeFilters` in `web/src/components/SearchForm.tsx`, or it has no chip and is not counted.
- The single tempo slider (#110) replaces the two sliders inside the panel and keeps this layout.

## Sources

- Issue [#119](https://github.com/Gemmon/Watify/issues/119)
- [FR-052 and FR-093](../requirements/functional.md)
