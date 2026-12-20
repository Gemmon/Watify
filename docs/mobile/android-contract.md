# Android client: behaviour contract

Numbered rules for what the Android client does against the Watify API. Code and tests are both written from this page: a test that disagrees with the code is settled here, and a gap is closed here first. Design and store rules are in [android.md](android.md); the API itself is `backend/openapi.json`.

Words: **access** and **refresh** are the two tokens of `POST /auth/login`; **API client** is the OkHttp client that talks to the API; **storage client** is the separate one for presigned URLs.

## S. Session

- S1. Every API request carries `X-Client: android` and `X-Client-Version: <versionCode>`, the app's own `BuildConfig.VERSION_CODE` (so the API logs show which versions are still in use, D-096). A request to `/auth/*` never carries `Authorization`; any other request carries `Authorization: Bearer <access>` when there is a session.
- S2. Both tokens and the last known user are stored together, encrypted with the Keystore key. If they cannot be decrypted they are removed and the user is a guest.
- S3. A 401 on a request that carried an access token starts a refresh with `POST /auth/refresh` (`refresh_token` in the JSON body), then the request is repeated once with the new access token. This includes reads that guests may make: an expired token answers 401 there too.
- S4. At most one refresh runs at a time. A request whose 401 belongs to an access token that has since been replaced is repeated with the current one, without another refresh. Ten parallel 401s make exactly one refresh.
- S5. The new pair is stored before any request is repeated with it.
- S6. A refresh answered 400 or 401 ends the session: tokens are cleared, the user is a guest, and the original 401 is returned. A refresh that fails in any other way (no network, 429, 5xx) keeps the tokens, and the original 401 is returned.
- S7. A repeated request that answers 401 again is not repeated a second time.
- S8. A refresh that finishes after a logout or after another sign-in does not overwrite the newer state.
- S9. At start, stored tokens give a signed-in session at once from the stored user, then `GET /me` updates it. No network keeps the session; only S6 ends it.
- S10. `login` stores the pair, reads `GET /me`, then the session is signed in. If `GET /me` fails the tokens are cleared and the failure is returned.
- S11. `logout` sends `POST /auth/logout` with the refresh token, ignores the result, and always clears the local session.
- S12. `register` sends the current app language and the terms version from `GET /auth/terms` that the user accepted. 202 does not sign in: the app shows "Check your email", and the link opens the web app.
- S13. `POST /me/password` returns a new pair, which replaces the stored one.
- S14. The app keeps a note of the API URL its stored data was written for. When it starts with another URL, or with no note (an install from before it), it drops the session, the player's queue, the uploads on the device and the listens not yet sent, before anything reads them. The theme stays.
- S15. Settings offers English, Polish, French, German and Spanish for guests and signed-in users. The app starts with the phone’s language when supported and uses English as the resource fallback. Signing in applies the account language from `GET /me` when present. A signed-in change saves through `PATCH /me` before applying the new language.
- S16. Sign in with Google (D-010, D-100, D-101): the login screen asks `GET /auth/google` and shows "Continue with Google" only when `enabled` with a `server_client_id`; no answer hides it. The button asks Credential Manager (`GetSignInWithGoogleOption` with that id as the server client id) for a Google ID token and posts it to `POST /auth/google/token` with `X-Client: android`; the pair in the body is stored and the user read as in S10. Closing the account picker shows nothing; any other Credential Manager failure shows one generic message and logs its details at debug level only. An API refusal is translated as other errors (N); 403 `google-email-not-authoritative` (D-101: a Google identity not yet linked whose email is neither Gmail nor in its Workspace `hd` domain) has its own message: sign up or sign in with email and password. When `GET /me` says the terms are not accepted, the terms dialog (U7) opens at once after signing in.

## N. Errors

- N1. Errors are RFC 9457 bodies. The message is chosen by the last segment of `type` first, then by status.
- N2. Known problem types use the same slug lookup as the web and display Android string resources in the active app language.
- N3. An unknown 429 uses the localized rate-limit message. A network failure uses the localized connection message.
- N4. Other problems display field messages when available, then the server detail or title. If the body is unreadable or has neither, the app displays a localized generic error.

## L. Lists

- L1. Lists are read by `cursor`; a null `next_cursor` is the end. There are no totals.
- L2. A page adds only items whose id is not in the list yet. One page loads at a time.
- L3. A refresh replaces the list only when it succeeds. An answer to a request made before the refresh is dropped.

## T. Tracks

- T1. The creator's name comes from `GET /users/{id}`, cached in memory per user and asked for once even when many rows need it at the same time. A page of tracks is shown together with its names. A name that cannot be read stays empty, never fails the list, and is asked for again next time.
- T2. Liked state comes from reading all pages of `GET /me/likes` once per session (100 per page, at most 20 pages). Guests have no liked state.
- T3. Like and unlike change the heart at once and put it back if the request fails.
- T4. A cover uses `cover_256_url` in lists and `cover_512_url` on the track screen. Its cache key is the track id and the variant, never the URL. Without one, the cover generated from the id is shown.
- T5. The app has no ratings. It shows each track's play and like counts (D-084, `stats` since #121): shortened in list rows (`1.2k plays · 34 likes`, `k` and `M` in every language, zero shown as zero), in full under the creator on the track screen, where a tap on the plays says they are counted once a day. TalkBack reads the full numbers. The like count on the track screen follows T3: a like or unlike changes it at once, and a failed request puts it back. Rows keep the count they were loaded with until the list is loaded again. The owner edits a track's details, changes its cover and deletes it (D-075, D-088).
- T6. A track can be played before its analysis ends. While `analysis_status` is `pending` on a `ready` or `published` track, the track screen says so and reads the track again until it is `done` or `failed`.
- T7. Only a `ready` or `published` track can be played. On any other, the track screen turns Play off, shows the state under the seek bar and has no "Add to queue". While the track is `uploaded` or `processing` it is read again as in T6, and Play turns on once it is ready.
- T8. "Edit details" holds two forms with their own save buttons, as on the web: the details with the cover, and below them the corrections of genre, style and BPM (D-055), for a `ready`, `published` or `held_for_review` track. Only changed fields are sent, and an emptied field brings the analysis back (C5). "Correct" under the player opens the same sheet; half tempo, double tempo and "Undo corrections" stay there.

## P. Playback

- P1. The stream URL comes from `GET /tracks/{id}/stream`. The storage client sends no `Authorization`, no `X-Client` and no `X-Client-Version`.
- P2. 403, 404, 409 and 422 for the stream skip the track as unavailable. Any other failure stops with a message.
- P3. A playback error on a loaded track asks for a fresh URL once per 10 seconds and resumes at the same position.
- P4. Played bytes are cached under the track id, at most 256 MB, least recently used first out.
- P5. Debug builds resolve `localhost` and every `*.localhost` name to 127.0.0.1. The host name in the URL does not change, because it is signed. Cleartext is allowed in debug builds only.
- P6. On the track screen, dragging on the waveform seeks (#127). The waveform is the track of the seek slider, so a tap, a drag and TalkBack all work as on any slider. While the finger moves, the bar and the time follow it and the player does not move. One seek is sent when the finger lifts, to the dragged position. Only the current track can be sought: when it cannot (another track is current), the slider is disabled and a drag in progress is dropped without a seek. Without peaks the slider draws a plain bar.
- P7. Swiping sideways on the cover of the track screen or on the mini player changes the track (#179): to the left is "next", to the right is "previous", with the same effect as the buttons, which stay. A swipe counts from 80 dp, or as a fling from 800 dp per second in the direction of the drag; a fling back takes it back. One swipe changes at most one track. Where there is no track to go to, the content moves a little, springs back and nothing changes. The waveform keeps its own drag (P6), pulling the cover down still minimises the player, and a swipe on the mini player never opens the side menu (M1). TalkBack gets both as custom actions of the mini player. Swiping the mini player up by 32 dp opens the player, as a tap does.
- P8. While a track plays, the app gets its neighbours in the queue ready, so that a change of track does not wait for the network: the details of the current, the next and the previous track, the stream links of the next and the previous one, and for the next one also the first 512 KB of audio, stored in the cache of P4. A link is used again while it has at least 10 minutes left; after a playback error a new one is asked for (P3). The player screen shows details it already has at once and reads them again behind them; only a 404 then replaces them. A failure to prepare shows nothing. Another user signing in, or signing out, drops what was prepared. Preparing makes no listen event (E1).
- P9. A track that is skipped stays in the queue as played, with its "Added" mark (#182): after "next", after choosing a later track (it moves to right after the current one; those jumped over stay upcoming), and after playing a track from outside the queue. "Previous" goes back through them one by one; once more than 3 seconds have played it first returns to the start of the current track. Only a track that is not available (P2) or that the user removes leaves the queue.

## E. Listen events

- E1. A listen opens at the first moment a track really plays, with one `start`. Pausing and resuming do not open another one.
- E2. A listen closes with one `end`: `complete` at the natural end, `skip` when another track takes its place, `stop` when the queue is emptied or the user logs out, `close` when the service ends.
- E3. `listened_ms` is the time really played, in track time: seeking adds nothing, and at another speed the clock time counts times the speed (D-085).
- E4. `source` is one of `search`, `playlist`, `feed`, `track`, `recs:for_you`, `recs:because_you_listened`, `recs:popular_in_genres`, `recs:more_like_this`. Browse, library and profile lists use `search`, `playlist` and `track`.
- E5. Each event has its own `client_event_id`, is stored on disk before sending, and keeps its id when sent again.
- E6. Batches hold at most 100 events. 2xx removes the batch. 4xx other than 401, 408 and 429 removes it too. Anything else keeps it for later.
- E7. Guests make no events. Logging out sends what is waiting and then drops the rest.

## U. Upload

- U1. Accepted audio types: `audio/*`, `application/ogg`, `video/mp4`, `video/webm`; 1 byte to 200 MiB. Covers: JPEG, PNG or WebP, at most 10 MiB.
- U2. Title 1 to 200 characters, description up to 5000, at most 10 tags of 1 to 40 characters.
- U3. Steps: `POST /tracks`, PUT the cover if there is one, PUT the audio, `POST /tracks/{id}/complete`, then read `GET /tracks/{id}` until it settles. If the app is closed after the last byte, the server finishes the upload without `complete` (D-074).
- U4. A PUT sends exactly the headers from the answer and a `Content-Length`. It never sends `Authorization`.
- U5. A retry after the PUT URL expired, or after 410 `upload-url-expired`, gets new URLs for the same draft with `POST /tracks/{id}/renew-upload`, which costs no quota (D-075). Only after 410 `upload-draft-expired` (24 hours) does it start a new draft.
- U6. No network, 408, 429 without `upload-quota-exceeded`, and 5xx are retried with backoff. Every other 4xx ends the upload with its message.
- U7. 403 `terms-not-accepted` shows the terms; accepting them (`POST /me/terms`) goes on with the same form. Anything else the API refuses that way (a comment, a change of a playlist) shows the terms too, and the user sends it again.
- U8. Status is read after 1 s, growing by half each time up to 5 s, for at most 10 minutes. `ready`, `published`, `rejected`, `failed`, `held_for_review` and `removed` are settled.
- U9. A track created with `publish_when_ready` is published by the server once it is ready (D-082); the API default is `false`. The upload form asks for it with a checkbox that is on at first. A `ready` track has a Publish button: it was created without it, its owner could not upload at that moment, or a moderator cleared it.
- U10. The Kotlin app remembers uploads made on this device until dismissed or published by hand; one the server published says so and opens its track. My uploads lists drafts and other retained tracks from any device with `GET /me/tracks`, on the web (#108) and in the app (#161). In the app it is a main screen: each track shows its state and, when it stopped, the reason; a `ready` one has Publish, a draft has Discard after a confirmation, which first stops this device's upload of it. Uploads of this device without a track in the list stand above it and lead to the upload screen. Tracks being processed are read again as in U8 while the screen is in front.
- U11. A draft made before the user has pressed Upload is created with `details_pending`; `PATCH /tracks/{id}` sends the final details and clears it. If the user picks another file, the PUT is stopped and the draft discarded with `DELETE /tracks/{id}` (D-075).
- U12. The form shows the cover found inside the picked audio file (D-093, #154) and sends it as a picked one. A picked cover wins; the remove button takes away the picked cover first, then the found one. The found cover is a file in the app's no-backup folder until no upload needs it.

## Y. Playlists

- Y1. An entry is addressed by the `position` the API returned, never by its index in the list: positions skip tracks the viewer may not see.
- Y2. After adding, removing or moving an entry the list is read again before the next change is possible.
- Y3. Moving up or down swaps with the neighbouring visible entry: `from` is its position, `to` is the neighbour's position.
- Y4. A playlist has a title (1 to 100 characters) and a visibility: public, link only (`unlisted`) or private (D-087). Link only shows a link icon and private a lock, both named for TalkBack; public shows nothing. There is no description.
- Y5. `removed = true` (by a moderator) shows a notice to the owner and turns every change off.
- Y6. The round button of a playlist plays it from the start. While that playlist is what the player plays, the button pauses and resumes it. Liked tracks has the same button; it plays the loaded part of the list (#161).
- Y7. A playlist's cover shows its `covers`: the first track in front (`cover_512_url` from 120 dp, else `cover_256_url`, cached as in T4) and strips of the second and the third behind it. A track without a picture shows the cover generated from its id, a sheet without a track the art of the playlist's id (D-097).

## C. Comments, safety and profile

- C1. Comments are 1 to 2000 characters and have one level of replies. A reply to a reply goes to its first-level comment.
- C2. The author may edit. The author and the owner of the track may delete, after a confirmation.
- C3. Anyone signed in may report a track, comment, playlist or user that is not theirs, with a reason and optional details up to 2000 characters.
- C4. Blocking a user asks first, then leaves their screen and removes their tracks and comments from what is shown.
- C5. Sending `null` clears a bio, an avatar or a correction. A field that did not change is left out.
- C6. Deleting the account needs the password and a confirmation, then ends the session.
- C7. Settings, next to the blocked people, has "My reports" for a signed-in user (D-083): a screen of its own with a back arrow (M1), read from `GET /me/reports` by `cursor` (L1 to L3). Each report shows the type of its target and its label, or "Content unavailable" when the caller may no longer see the target, the date it was filed, and a coarse status: open, resolved with action taken, or resolved with no action (a resolved report without an outcome reads as no action, as on the web). Nothing else about the report is shown.
- C8. A comment a moderator removed reaches only its author, with `removed` set. It shows a note in the error colour, "A moderator removed this comment. Only you can see it.", has no Reply and no Edit, and can still be deleted.

## M. Navigation

- M1. The menu and its swipe gesture exist only on main screens: Home, Search, Browse, Library, My uploads, Liked tracks and History. A main screen has the menu button only, no back arrow: back from it always leads Home, which the system back and the menu already do. Detail and form screens, profiles among them (the user's own too), have a back arrow only.
- M2. A guest who starts something that needs an account goes to the login screen and returns to the same place.
- M3. Interface text comes from string resources in English, Polish, French, German and Spanish (S15, D-091) and is never written in code; `android/scripts/check-literals.sh` checks it. Genre and style names stay English, and so do the terms of use, the privacy policy and the copyright and takedown policy.
- M4. For a signed-in user the menu lists their 8 newest playlists from `GET /me/playlists`, in the order of the API, without those a moderator removed, and "All playlists (N)" when there are more; N counts at most the first 100. They are read after signing in, after a playlist is created, changed or deleted in the app, and when the menu opens. The first load shows nothing, a refresh keeps the old list, an error with no older list shows "Try again", and without playlists the section is not there (D-089).

## V. Version and updates

The app is installed from the website, not from a store (D-096), so it asks the API whether a newer release exists. Download goes through the phone's browser.

- V1. At start and when the app comes to the foreground, if the last check was more than 24 hours ago, the app reads `GET /app/android`. A debug build never checks by itself.
- V2. The check is silent: no network, a 429 or any other failure shows nothing. A 404 `no-android-release` is an answer (no release yet): nothing to offer. The time of the last answer is stored in DataStore (`update_last_check`); a failed try is not stored, the same process does not try again before 24 hours, never in a loop, and the next start tries again.
- V3. When `version_code` is greater than the app's own `BuildConfig.VERSION_CODE` and the phone's SDK is at least `min_sdk`, the app shows a dialog "Update available", with the version name, the notes and two buttons, "Download" and "Later". It never blocks the app: back and "Later" close it.
- V4. "Download" opens `/api/app/android/apk` on the web's address (`BuildConfig.WEB_BASE_URL`) in the phone's browser, which downloads and installs it as the first time. The app asks for no install permission of its own, and never calls that path through its own HTTP client (the 302 would be followed and the APK downloaded in the app). The `download_url` of the answer is not used or stored.
- V5. "Later" stores that version code and the time (`update_later_code`, `update_later_at`); the dialog does not come back for that version for 7 days, and comes back at once for a newer one. Back closes the dialog without storing anything, and the next check is 24 hours away anyway (V1).
- V6. Settings, signed in or not, shows the app's version (name and code) and "Check for updates", which checks at once, regardless of V1's 24 hours, V5's 7 days and a debug build. Its states: checking, "Watify is up to date" (also when there is no release yet), "Version X is available" with a "Download" button (V4) and the dialog of V3, and "Couldn't check for updates". Unlike V2, a failure is shown here, because the user asked.
- V7. Settings, in the About section next to the legal documents, shows "Licenses" and "Source code" (D-103, AGPL-3.0-or-later). Each opens in the phone's browser, as V4 does, and does nothing visible when no browser can: "Licenses" opens `/legal/licenses` on the web's address (`BuildConfig.WEB_BASE_URL`), "Source code" opens `https://github.com/Gemmon/Watify`. Both show for a guest too.
