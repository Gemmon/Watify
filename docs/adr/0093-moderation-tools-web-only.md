# D-093. Moderator and admin tools stay on the web

- Status: accepted
- Date: 2026-12-18
- Decided by: the owner
- Log: [decisions log](../decisions-log.md)

## Context

D-029 and D-043 give Watify a moderation queue and an admin role, and D-083 adds a user directory with account actions, timed suspensions and role changes. Only the web client has screens for them (`admin.moderation`, `admin.users` and `admin.users.$userId`). The Android app has none, and the question was whether it should. None of D-029, D-043 or D-083 says that it should.

## Decision

Moderator and admin tools are in the web client only. The Android app does not get:

- the moderation queue (`GET /admin/moderation`, `POST /admin/moderation/{target_id}/actions`);
- the user directory and account actions (`GET /admin/users`, `GET /admin/users/{user_id}`, `PUT /admin/users/{user_id}/role`).

What users do themselves stays on Android: reporting (rule C3 of the [contract](../mobile/android-contract.md)), blocking (C4), the status of their reports (C7), and the outcomes of moderation they can see: banned account and upload ban messages, held and removed uploads, removed playlists (Y5) and removed comments (C8).

This amends nothing. It states a scope that the earlier decisions left open.

## Reason

A handful of moderators serve fewer than 1,000 users (D-001). Google Play's user-generated content policy asks an app for reporting and blocking, which Android has, and does not ask for moderator tools in the app. The admin screens (actions, timed suspensions, role changes with the active-admin locks of D-083) are the most complex part of the client. On Android they would double the work and the risk of a mistake on a screen that can ban people. A moderator who is away from a computer can open the web client in the phone's browser, so the "timely responses" the store policies ask for do not depend on an Android screen.

## Alternatives considered

- **A full admin area on Android:** the same screens and locks twice, for a few users.
- **A read-only moderation queue on Android:** half of the work of the full area, and a moderator still has to go to the web to act.
- **Opening the web admin pages from the app:** a second sign-in path and a link that leaves the app, for pages the phone's browser already opens.

## Consequences

- The Android client has no admin or moderator screens, and its contract has no rules for them. A check of Android against the web does not count their absence as a gap.
- If the number of moderators or the store policies change, a new decision brings the tools to Android.
