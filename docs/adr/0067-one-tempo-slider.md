# D-067. One tempo slider that looks 10 BPM to both sides

- Status: accepted
- Date: 2026-12-14
- Decided by: the user, on the main agent's proposal (#110)
- Log: [decisions log](../decisions-log.md)

## Context

The search panel had two sliders, for the lowest and the highest BPM. A listener has a tempo in mind, not two limits, and setting two sliders for it is slow, on a phone above all.

## Decision

- One slider, 40 to 220 BPM. It finds tracks from 10 BPM below to 10 BPM above the chosen tempo.
- "Any BPM" is a checkbox of its own and is on by default. Moving the slider turns it off; turning it off by hand takes the tempo the slider rests on.
- The text by the slider names the tempo ("128 BPM ±10"), the chip names the limits ("118 to 138 BPM").
- The address and the API keep `bpm_min` and `bpm_max`. An older link with another range is read as 10 BPM around its middle: 100 to 140 becomes 110 to 130.
- While the slider is dragged it ticks quietly in the chosen tempo, and stops when let go; after a change with the keyboard it ticks for two more seconds. It keeps quiet while music plays.
- A button by the slider turns the ticking off. The choice is kept in `localStorage` (`watify.bpm-tick`), never sent to the API. The ticking is on by default.
- The panel still applies on "Show results" (D-066). Browse keeps its BPM buckets.
- The Android app does the same in its search filters: one slider, "Any BPM", and the same button with a speaker by the slider to turn the ticking off. The ticking is the web's wooden knock, drawn in code, louder than in a browser for a phone speaker; it stops when the finger leaves the slider and, after a change without dragging (TalkBack), two seconds later. The choice is kept in the app's settings file (DataStore key `bpm_tick`), never sent to the API. The Android search has no address, so there is no older range to read.

## Reason

One move instead of two for the common question, "something around this tempo". The ticking lets a listener who does not know the number find it by ear. Keeping the two limits in the address means no API change, and an older link still opens. One width everywhere means the slider, the chip and the results always agree.

## Alternatives considered

- **Keep two sliders:** any range is possible, but the common case takes two moves.
- **An end of the slider means "any":** it hides the state, and 40 or 220 BPM could not be chosen.
- **A `bpm` parameter in the address:** a second way to say the same thing.
- **Keep the range of an older link until the slider moves:** the slider would show a tempo that is not what was searched.
- **A recorded click:** a file to load and license, for a sound Web Audio makes in a few lines.

## Consequences

- A browser may hold sound back until the first touch ends, so the very first drag on a phone can be silent.
- A range of another width can be reached only through Browse.
- A track tagged at half or double the tempo is not found, as before.
- On Android the tick choice lives on the device, apart from the browser's: turning it off in one does not turn it off in the other.

## Sources

- Issue [#110](https://github.com/Gemmon/Watify/issues/110)
- [FR-052 and FR-093](../requirements/functional.md)
