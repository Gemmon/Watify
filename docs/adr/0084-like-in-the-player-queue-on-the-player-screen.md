# D-084. The heart with the player controls; the queue on the player screen

- Status: accepted
- Date: 2026-12-17
- Decided by: the user, after trying the app (#113)
- Log: [decisions log](../decisions-log.md)

## Context

The heart was only on the track page (web) and the player screen (Android). A listener who hears something they like had to open the track first. On Android the mini player had a queue button in the place where a heart is wanted, and the queue opened as a sheet of its own.

## Decision

- Web: the player has the heart of the current track with its other controls, for a signed-in listener. Its name includes the track ("Like: Night tram"), so it is not confused with the heart on the track page.
- Android: the mini player has the heart of the current track in place of the queue button; one view model follows the current track. A guest's tap leads to the login, as elsewhere.
- Android: the queue is a section of the player screen, under the details: now playing, the next ten tracks with "Show all", and the played ones behind "Show played". Jumping, moving, removing and clearing what was added work as in the sheet. The sheet and the queue button of the player's top bar are gone; the menu's "Queue" opens the player screen scrolled to the queue.

## Reason

Liking what plays now is the commonest wish while listening, and it belongs where the playing controls are. The queue is about what plays, so it sits with the player, and one place for it is simpler than a sheet reached from three buttons.

## Alternatives considered

- **Keep the queue button next to a new heart in the mini player:** too many targets for a 360 dp bar.
- **Keep the sheet as well:** two places that show the same thing.
- **The whole queue, without "Show all":** a long playlist would push similar tracks and comments out of reach.

## Consequences

- On Android the queue is one scroll away on the player screen, not one tap from every screen; the menu's "Queue" goes straight to it.
- The Maestro playback flow reaches the queue through the menu.
