# D-070. Android: main screens have the menu only, profiles a back arrow only

- Status: accepted
- Date: 2026-12-16
- Decided by: the user, after trying the app on a phone (#112)
- Log: [decisions log](../decisions-log.md)

## Context

Every main screen of the Android app but Home (Search, Browse, Library, Likes, History, profiles) showed a back arrow next to the menu button. Back from a main screen always leads Home, so the arrow did what the system back and the menu's "Home" already do. Profiles counted as main screens, also the profile of another user opened from a track.

## Decision

- A main screen (Home, Search, Browse, Library, Likes, History) has the menu button only, with no back arrow.
- A profile, the user's own or another user's, is a detail screen: a back arrow only, no menu button and no swipe gesture. "My profile" stays in the menu.
- Detail and form screens keep their back arrow, the only way back on the screen.
- Rule M1 of the [Android behaviour contract](../mobile/android-contract.md) says this.

## Reason

Two controls that lead to the same place on every main screen are noise; Material shows the menu alone at the top level. On a profile the menu has nothing to offer that back and Home do not, and the arrow returns to the track the profile was opened from.

## Alternatives considered

- **Keep the arrow and the menu on main screens:** the arrow repeats the system back.
- **Keep the menu on profiles:** the user found it pointless there.
- **No arrow anywhere, system back only:** detail and form screens would have no visible way back.

## Consequences

- From a profile, the other main screens are one step further: back first, then the menu.
- `BackAndMenuButtons` is gone; a new main screen uses `MenuButton`, a new detail screen `BackButton`.

## Sources

- [D-068](0068-android-from-watsound.md), rule M1 in [the Android contract](../mobile/android-contract.md)
