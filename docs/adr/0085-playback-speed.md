# D-085. Playback speed, with the tempo heard

- Status: accepted
- Date: 2026-12-17
- Decided by: the user, on the main agent's proposal (#113)
- Log: [decisions log](../decisions-log.md)

## Context

Issue #113 asks for a choice of speed for a recording. Watify groups and finds tracks by tempo (D-020, D-067), so a listener who speeds a track up also wants to know the tempo they now hear: a 128 BPM track at 1.10× plays at 140.8 BPM.

## Decision

- The listener sets one playback speed, 0.5× to 2× in steps of 0.01, for every track. It is kept on the device only, never sent to the API: in `localStorage` (`watify.playback-speed`) on the web and in the settings file (DataStore key `playback_speed`) on Android. 1× leaves no key behind.
- The pitch stays as recorded: `preservesPitch` on the web, ExoPlayer's speed (Sonic) on Android.
- Web: a button with the speed ("1.10×") in the player opens a slider with "Back to 1×" and a line with the tempo heard. The player bar shows the tempo heard next to the time, and the track page adds it after the recorded BPM when the speed is not 1×.
- Android: the same button sits on the player screen, left of the like button, and opens a sheet with the slider. The details card adds the tempo heard to "Tempo" when the speed is not 1×. The playback service reads the speed from the settings and applies it; the notification's progress moves at it.
- `listened_ms` counts track time on both clients: a minute at 2× counts two minutes of the track. The web already counted `currentTime`; Android's listen tracker multiplies the clock time by the speed it played at (rule E3).
- Search, the tempo slider, Browse buckets and recommendations keep the track's own BPM.

## Reason

A speed that holds for every track is one choice to make, the way a DJ sets a deck, and fits a listener who wants music faster or slower in general. Showing the tempo heard turns the speed into the tempo the listener is after. Counting track time keeps a play at 30 seconds of the track (FR-065) and taste the same whatever the speed. Keeping it on the device means no API or schema change.

## Alternatives considered

- **Speed only, without the tempo:** simpler, but the tempo is what Watify is about.
- **A speed set by the uploader for everyone:** changes the work, needs an API and a migration, and a listener could not undo it.
- **A speed per track:** more to remember and to explain; one speed answers the common wish.
- **Lists and search at the tempo heard:** filters would stop matching what the tags and the API say.
- **Count wall time for `listened_ms`:** at 2× a whole track would count half, and a play would take 15 seconds.

## Consequences

- The speed on the web and on Android are separate, as each lives on its device.
- At 2× a short track reaches 30 seconds of track time in 15 seconds of listening, and counts as a play.
- The tempo heard rests on the analysed or corrected BPM: a wrong BPM gives a wrong tempo heard, as it gives a wrong group.
