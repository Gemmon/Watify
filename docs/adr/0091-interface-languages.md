# D-091. Interface languages

- Status: accepted
- Date: 2026-12-17
- Decided by: the owner
- Log: [decisions log](../decisions-log.md)

## Decision

Watify supports English (`en`), Polish (`pl`), French (`fr`), German (`de`) and
Spanish (`es`) on the web, on Android and in account emails. Web locale JSON, Android
string resources and the backend email texts are the respective sources of truth.

The interface uses the first available supported language in this order:

1. The signed-in account's locale.
2. The choice stored on the current client.
3. The browser's or phone's language preferences.
4. English.

The backend uses the account locale for email when available. It then uses the first
supported primary tag in the request's `Accept-Language`, ordered by quality value,
and falls back to English. `POST /auth/register` accepts a locale for the first email.
The nullable `users.locale` field is returned by `GET /me` and can be set or cleared
through `PATCH /me`.

The owner chose on 2026-12-17 to use agent-written translations without human review.
The terms of use, privacy policy and copyright and takedown policy remain available
only in English. Genre and style names retain their English Discogs labels.

## Reason

A saved account preference follows the user between clients. Local and device
preferences cover visitors and accounts without a saved locale. Each client keeps its
translations in the format its UI already reads.

## Consequences

Migration 0020 adds the nullable locale without backfilling existing accounts. The
language picker lets users switch to English if translated wording is unclear.

## Sources

- [Issue #117](https://github.com/Gemmon/Watify/issues/117) and the scope agreed with the owner on 2026-12-17.
