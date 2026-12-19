# D-098. Search shows results while the user types, on the web and on Android

- Status: accepted
- Date: 2026-12-19
- Decided by: the team, on issue #167
- Log: [decisions log](../decisions-log.md)

## Context

Search waited for the user to finish. The web's search box in the header and the field on `/search` did nothing until Enter or "Search" was pressed, and the Android search screen waited for the keyboard's search action (#167). `GET /search` already ranks by best match and has a p95 budget of 200 ms on 10,000 tracks (D-020).

## Decision

- **A pause of about 300 ms** after the last key starts a search. One request goes out per pause, never one per key, and an answer that arrives after a newer one is dropped (cancelled on Android).
- **Web header box:** from 2 characters, a list under the box shows the best matches (sort `relevance`): up to 5 tracks and up to 3 people, then "See all results", which opens `/search?q=`. It follows the ARIA combobox pattern: arrow keys move through the rows, Enter opens the highlighted row or, with no row highlighted, `/search?q=`; Escape, a click outside and moving focus away close it.
- **Web `/search`:** the search field updates the results after the pause. The address follows with `replace`, so typing adds no history entry for each key. The filters panel still waits for "Show results" (D-066).
- **Android search screen:** the results update after the pause. The keyboard's search action still searches at once.
- Results already on screen stay while the next ones load, so nothing flashes.

## Reason

Seeing the results while typing is what people expect from a search field, and it lets them stop as soon as the track shows up. The pause keeps the load at about one request per word typed, which the search budget allows without a new search engine. Two characters avoid a list of near-random matches for a single letter.

## Alternatives considered

- **Search on every key:** many requests for each word, and answers arriving out of order.
- **Typing in the header box opens `/search` at once:** it takes the user away from the page they were on before they have chosen anything.
- **Change only `/search` and leave the header box as is:** the box above every page is where most searches start.
- **Web only, Android later:** the two clients would behave differently for the same feature.

## Consequences

- Searches per user go up, from one per Enter to about one per pause; still far inside the 200 ms p95 budget at MVP scale.
- The filters panel keeps its explicit "Show results", so a half-set filter is never applied while it is being set.
