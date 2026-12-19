# Functional requirements

What Watify must do for the MVP, grouped by area. Every row traces to [plan.md](../../plan.md) (`plan.md § <n>`), a decision in [the decisions log](../decisions-log.md) (`D-xxx`) and/or an issue of [the approved split](../plan/issues.md) (`#<n>`). Quality attributes (latency, security, privacy, cost, store rules) are in [non-functional.md](non-functional.md). Terms are explained in the [glossary](../glossary.md).

- Status: initial version, 2026-11-22, written before any application code exists. The issues' `Done when` lines are the binding acceptance tests; when an issue changes one, update the matching row here in the same pull request.
- IDs are stable. Never renumber; retire a row by changing its priority to `Won't` and saying why in the acceptance criterion.

## How priorities were assigned

The inputs do not assign MoSCoW priorities, so this file derives them with one rule:

| Priority | Rule |
|---|---|
| Must | In the MVP scope (D-009, D-010, D-029, `plan.md` "In scope") and needed for a closed-beta journey or a store rule. |
| Should | Planned in an issue, but the beta can open with a workaround if it slips. |
| Could | Mentioned in the plan as polish; nothing depends on it. |
| Won't | Listed under "Not in the MVP" in `plan.md` or deferred by a decision. |

## Accounts and auth

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-001 | Users register with email and password and accept the current terms version in the same request. | Must | `POST /auth/register` without terms acceptance is refused with a problem+json 4xx, and with it creates an unverified user plus a `terms_acceptances` row for the current version. | plan.md § 6, D-010, D-029, #14 |
| FR-002 | After registration the API sends a verification email over SMTP with a signed, single-use link valid for 24 hours. | Must | In tests the console mailer captures the link, following it once marks the account verified, and following it a second time or after 24 hours is refused. | plan.md § 6, D-010, #14 |
| FR-003 | Users log in with email and password and receive a 15-minute access JWT and a 30-day refresh token. | Must | A valid login returns an access token whose `exp` is 15 minutes after `iat` and a refresh token, set as a cookie for the web and returned in the JSON body when the request carries `X-Client: android`. | plan.md § 6, D-022, #14 |
| FR-004 | Every refresh rotates the refresh token. | Must | `POST /auth/refresh` with a valid refresh token returns a new access token and a new refresh token, and the old refresh token is not accepted again. | plan.md § 6, D-022, #14 |
| FR-005 | Presenting an already-rotated refresh token revokes its whole token family. | Must | After a rotated token is replayed, that request returns 401 and the newest refresh token of the same family also returns 401. | plan.md § 6, D-022, #14 |
| FR-006 | Logout revokes the current refresh token. | Must | After `POST /auth/logout`, refreshing with the same token returns 401. | plan.md § 6, #14 |
| FR-007 | Users reset a forgotten password through an emailed single-use link. | Must | `POST /auth/password/forgot` sends a reset link (captured from the console mailer in tests), `POST /auth/password/reset` with its token sets the new password, and the old password no longer logs in. | plan.md § 6, D-010, #14 |
| FR-008 | Auth responses never reveal whether an email has an account. | Must | Login with an unknown email and login with a wrong password return the same status and problem body, and forgot-password returns the same response for known and unknown emails. | plan.md § 6, #14 |
| FR-009 | Register, login, refresh and password reset are rate-limited per IP and per email. | Must | Exceeding the configured limit on any of these endpoints returns HTTP 429 with a problem+json body. | plan.md § 6, D-022, #14 |
| FR-010 | Web users sign in with Google through the authorization-code flow with PKCE, state and nonce, run by the API. | Must | `GET /auth/google/start` redirects to Google with a code challenge, state and nonce, and a valid return to `GET /auth/google/callback` sets the refresh cookie and redirects into the app. | plan.md § 6, D-010, #15 |
| FR-011 | Android users sign in with Google through Credential Manager and post the Google ID token to the API. | Must | `POST /auth/google/token` accepts valid ID tokens issued for the web and the Android client ids and returns 401 for a wrong audience, an expired token or an unverified email. | plan.md § 6, D-025, #15 |
| FR-012 | A Google identity links to an existing account only when Google reports the email as verified and the existing account's email is already verified; an unverified existing account is taken over instead. | Must | Signing in with a verified Google email equal to a verified user's email adds an `auth_identities` row to that user and creates no second account; for an existing account whose email was never verified, Google sign-in clears its password (the old password no longer logs in), revokes all its refresh-token families and marks the email verified. | plan.md § 6, D-010, #15 |
| FR-013 | Accounts first created through Google accept the terms before they can post. | Must | A Google-created account is refused upload and comment until it accepts the current terms version. | D-029, #15 |

## Profile, deletion and export

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-014 | Users view and edit their profile: display name, bio and an avatar uploaded through a presigned PUT. | Must | `PATCH /me` with a new display name and bio returns 200, and `GET /me` then returns the new values and a presigned avatar URL that serves the uploaded image. | plan.md § 6, #16 |
| FR-015 | Users change their email address; the change takes effect only after the new address is verified. | Must | After a change request the old address still logs in, and the new address logs in only after the link sent to it (captured from the console mailer in tests) is followed. | plan.md § 6, #16 |
| FR-016 | Users change their password. | Must | After a password change, login with the old password fails and login with the new one succeeds. | plan.md § 6, #16, #34 |
| FR-017 | Users delete their account in the app after re-entering their password or re-authenticating recently. | Must | `DELETE /me` without the re-authentication is refused, and with it returns success, marks the account deleted and makes its refresh tokens return 401. | plan.md § 6, D-029, #16 |
| FR-018 | Account deletion removes the user's content and storage objects and anonymises their listen events; content with an open report is kept, hidden and without the user's name, until the report is resolved or 90 days pass. | Must | After the `delete_account` job, no database row references the user except anonymised listen events and no storage object remains under the prefixes of their tracks, except that content with an open report belongs to a tombstone account, is visible only to moderators, and is purged with its objects once its reports are resolved or 90 days after the deletion. | plan.md § 6, D-029, #16 |
| FR-107 | Deleting an account that had an upheld copyright strike or a ban keeps a `banned_identities` row, and registration and Google sign-in refuse that email. | Must | After a user with one upheld strike deletes the account, `banned_identities` holds the SHA-256 of the normalised email with reason and strike count and no other personal data, and registering or signing in with Google with that email (any letter case) is refused. | plan.md § 6, § 10, D-029, #16, #26 |
| FR-019 | A public web page lets a person delete their account without installing the app. | Must | A Playwright test deletes an account from the public deletion page and that account can no longer log in. | plan.md § 6, § 11, D-029, #16, #34 |
| FR-020 | Users export their personal data as JSON. | Must | `GET /me/export` returns JSON that contains the user's profile, track metadata, likes, playlists, follows, comments and listening history. | plan.md § 6, D-029, #16 |

## Upload and processing

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-021 | An uploader creates a draft track and receives a presigned PUT URL for the original file and optionally one for a cover. | Must | `POST /tracks` with title, description, tags and visibility returns a track in `draft` and a PUT URL that expires after 15 minutes and only accepts the declared content type. | plan.md § 4, D-017, #9 |
| FR-022 | Uploading requires acceptance of the current terms version. | Must | `POST /tracks` from a user without an acceptance of the current terms version is refused with a problem+json 4xx and creates no draft. | plan.md § 10, D-029, #9, #27 |
| FR-023 | Completing an upload checks the object size, queues processing and is idempotent. | Must | `POST /tracks/{id}/complete` sets `uploaded` and queues exactly one `process_track` job for an object of at most 200 MB, returns the same state without a second job when repeated, and sets `rejected` and deletes the object when it is larger. An upload whose client never calls `complete` ends the same way within 5 minutes of its last byte, processing included (D-074 names the limits). | plan.md § 4, D-017, D-074, #9 |
| FR-024 | One state machine owns every track transition between draft, uploaded, processing, ready, published, rejected, failed, held_for_review and removed. | Must | API tests walk draft to uploaded to processing to ready to published, and a request for an illegal transition returns an error and leaves the state unchanged. | plan.md § 4, #9 |
| FR-025 | Each user has a configurable daily upload quota with a default of 20. | Must | With the default quota, the 21st `POST /tracks` by one user on one day is refused with a problem+json error and creates no draft. | plan.md § 4, #9 |
| FR-026 | The worker validates content with ffprobe and rejects files without an audio stream or longer than 20 minutes. | Must | A non-audio fixture and an over-length fixture both end in `rejected` with a stored reason, and their original objects are deleted. | plan.md § 4, D-017, #10 |
| FR-027 | The worker transcodes each accepted upload once to AAC-LC, 48 kHz stereo `.m4a` with faststart, with a loudness target of -14 LUFS. Lossy inputs below 160 kbps use a 128 kbps target. Lossless inputs, unknown bitrates and lossy inputs at or above 160 kbps use 160 kbps. | Must | ffprobe reports AAC-LC near 128 kbps for 96 and 128 kbps MP3 fixtures, and near 160 kbps for 192 kbps MP3 and FLAC fixtures. The loudness fixtures measure -14 ± 1 LUFS at either target. | plan.md § 4, D-018, D-072, D-090, #10 |
| FR-028 | The worker produces waveform peaks (1,000 bins, JSON) and WebP covers at 512 and 256 pixels. | Must | After processing, `peaks.json` holds 1,000 values and, when a cover was uploaded, `cover-512.webp` and `cover-256.webp` exist under the track's key prefix. | plan.md § 4, D-018, #10 |
| FR-029 | Originals expire one hour after successful analysis, or seven days after terminal analysis failure. The worker sweeps expired originals each time it starts, with a daily backstop. The stream is kept for playback and re-analysis. | Must | Successful and terminally failed analyses set the expected deadlines. A successful retry shortens a later deadline. The worker deletes expired originals each time it starts, in the background, and exits idle while later deadlines are pending. | D-016, D-051, D-090, #120 |
| FR-030 | Drafts that are never completed are removed after 24 hours together with their objects. | Should | The periodic cleanup job deletes a draft older than 24 hours whose file never arrived and every storage object under its prefix; a draft whose file did arrive is finished instead. | #9 |
| FR-031 | The uploader sees processing status and, once ready, the analysis results and media URLs. | Must | `GET /tracks/{id}` returns the status and, for a `ready` track, BPM, key, genre and presigned cover and peaks URLs that return 200. | plan.md § 4, #9 |
| FR-032 | The uploader publishes a ready track, or asks at upload for it to be published when ready. | Must | `POST /tracks/{id}/publish` on a `ready` track moves it to `published` and sets `published_at`; a track created with `publish_when_ready` gets there after processing with no further request, unless it is held, rejected or failed or its owner may no longer upload. | plan.md § 4, D-082, #9 |
| FR-117 | The uploader edits a track's title, description, tags and visibility from its web track page or My uploads. | Should | `PATCH /tracks/{id}` changes only the fields sent by an eligible owner and updates search. Other users get 404. The editor shows errors for upload bans and other refusals, including `rejected` or `removed` tracks. | D-075, U6, #108 |
| FR-120 | The owner changes or removes the cover of a processed track on web and Android; the audio does not change. | Should | `POST /tracks/{id}/cover` and `/cover/complete` on a published track lead to new cover URLs that serve a 512 px image of the new picture, with the stream unchanged; a file that is not an image answers 422; `DELETE /tracks/{id}/cover` clears both sizes; other users get 404. | D-088, #122 |
| FR-121 | The owner deletes a track whose upload has ended, after confirming, on web and Android. | Should | After `DELETE /tracks/{id}` the track, its likes and its entries in other users' playlists are gone, positions are contiguous, and no object remains under its prefix; with an open report it is `removed`, hidden from everyone and erased by `tracks.purge_deleted` once the report is resolved or 90 days later; `uploaded`, `processing` and `removed` tracks answer 409. | D-088, #122 |
| FR-111 | The uploader renews an expired upload link, or discards an upload they do not want. | Should | `POST /tracks/{id}/renew-upload` returns working links for the same track without counting towards the daily quota; `DELETE /tracks/{id}` on a draft removes the track and its objects. | D-075, U6 |
| FR-112 | My uploads lists the signed-in user's retained tracks and their status. | Must | `GET /me/tracks` pages only the caller's tracks, newest first, with status filtering and owner-visible reasons. The web page includes active browser transfers once per draft, allows publishing a ready track after leaving the upload form, and stops a locally managed draft before discarding it. | #108 |
| FR-113 | The uploader adds several audio files in one web upload, with a title per file and shared details. | Should | A Playwright test picks more files than the quota allows: the extra one is refused with the time a slot opens, one title is edited, shared tags are set, and after leaving the page the others are published. At most two files are sent at once. | D-080, #114 |
| FR-122 | The web accepts supported PCM WAV and AIFF up to the 200 MB limit after lossless FLAC conversion. The file sent must be at most 20 minutes. Preparation shows progress and can be cancelled. | Must | A supported WAV picked in the browser is sent as `audio/flac`, decodes to the same PCM samples and the track becomes ready. Multipart resume uses the FLAC. If conversion is unavailable or fails, the selected file is sent and the same limits apply. | D-090, #120 |
| FR-124 | The upload form shows the cover found inside the picked audio file, and the track gets it unless the uploader picks another or removes it. | Should | Picking an MP3, FLAC or M4A, and on the web a WAV or AIFF, with an embedded JPEG, PNG or WebP of at most 10 MB shows it in the form, and what the form shows is what is sent; each file of a batch has its own; a file with no picture or a damaged one uploads as before. | D-093, #154 |

## Playback and streaming

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-033 | `GET /tracks/{id}/stream` returns JSON `{url, expires_at}` with a presigned GET URL valid for 1 hour, decided by the shared visibility helper: the track is published, its visibility allows the caller and no block exists either way; owners always. | Must | For a published public track the endpoint answers 200 with a `url` that serves the `.m4a` and an `expires_at` about 1 hour ahead; for another user's unpublished track, another user's private track, or a track whose owner blocked the caller (or was blocked by them) it answers with a problem+json 4xx and no URL; the owner always gets a URL. | plan.md § 4, D-018, D-023, #10 |
| FR-034 | Players seek with HTTP Range requests on the stream URL. | Must | A GET with a Range header on the presigned stream URL returns HTTP 206 with the requested byte range. | plan.md § 4, D-018, #8, #10 |
| FR-035 | Clients replace an expired stream URL during a long session without stopping the queue. | Should | A web or Android session that plays past the 1-hour expiry fetches a new URL through the API and playback continues. | #31, #36 |
| FR-036 | Adaptive streaming (HLS). | Won't | The MVP stores one progressive `.m4a` per track and serves no HLS playlists; HLS is reconsidered only if buffering problems show in data. | plan.md (Not in the MVP), D-018 |
| FR-118 | Listeners set one playback speed, 0.5× to 2× in pitch, kept on their device, and see the tempo it plays at (the track's BPM times the speed). | Should | On the web and on Android the speed reaches the audio element or ExoPlayer and holds for the next track and after a restart; a 128 BPM track at 1.10× shows 140.8 BPM; a listen at 1.5× reports `listened_ms` in track time. | #113, D-083 |

## Audio analysis

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-037 | Every processed track gets BPM with confidence and an octave flag, key and scale, loudness, top-3 styles with scores, a top-level genre, a top style and an embedding. | Must | After processing a fixture, its `track_analysis` row has non-null bpm, bpm_confidence, key, scale, loudness_lufs, top_genre and top_style, three genre entries, and an embedding row exists for the track. | plan.md § 5, D-005, #11 |
| FR-038 | BPM detection is accurate on click-track fixtures, allowing half or double time when flagged. | Must | For the 90, 120, 128 and 174 BPM click tracks the stored BPM is within ± 2, or exactly half or double with the octave flag set. | plan.md § 5, #11 |
| FR-039 | Genres are grouped under the 15 top-level Discogs genres. | Must | Every stored `top_genre` is one of the 15 headings and each CC0 genre fixture gets the top-level genre recorded for it in `LICENSES.md`. | plan.md § 5, D-005, #11 |
| FR-040 | Every analysis row records analyzer, model_id and model_version. | Must | No `track_analysis` row has a null analyzer, model_id or model_version. | plan.md § 5, D-005, #11 |
| FR-041 | Exact and near duplicates of existing Watify tracks are held for review with the matched track id. | Won't | Dropped by D-062 (2026-12-11): the owner does not want copies held. Was: uploading a fixture twice and a re-encoded MP3 copy of it puts the second and third uploads in `held_for_review` with `matched_track_id`, and a different fixture is not held. | plan.md § 5, D-019, #12 |
| FR-042 | An AcoustID lookup flags uploads that match a known released recording, and is skipped cleanly when no key is set. | Won't | Dropped by D-062 (2026-12-11): no AcoustID lookup. Was: with a key configured a matching recording is stored as evidence and the track is held, and with `ACOUSTID_API_KEY` unset processing completes without error. | plan.md § 5, D-019, #12 |
| FR-043 | Uploaders correct genre, style and BPM (including ×2 and ÷2), and corrections are stored apart from the analysis as labelled data. | Must | `PUT /tracks/{id}/overrides` by the owner changes the genre and BPM shown in track JSON, browse and search while the `track_analysis` row stays unchanged, and the same call by another user returns 403. | plan.md § 5, § 8, #23 |
| FR-044 | A backfill runs a new analyzer version beside the old one, and a config switch moves reads to it. | Should | After a backfill with a fake v2 analyzer, v1 and v2 rows coexist and setting `ACTIVE_ANALYZER_VERSION` to v2 makes search, browse and recommendations read v2. | plan.md § 5, D-005, #13 |

## Browse by genre and BPM

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-045 | `GET /genres` lists the 15 top-level genres with their styles and track counts. | Must | On seed data the response holds 15 genres whose styles and counts match the seeded published tracks. | plan.md § 8, #23 |
| FR-046 | `GET /tracks` filters published tracks by genre, style and BPM range and sorts by new or popular. | Must | On seed data every returned track has the requested effective genre and an effective BPM inside the range, in the requested order. | plan.md § 8, #23 |
| FR-047 | Browse groups tracks into BPM buckets: under 80, 80-99, 100-119, 120-139, 140-159 and 160+. | Must | The browse page shows the six buckets with counts equal to the number of seeded published tracks in each range. | plan.md § 8, #23 |
| FR-048 | Tracks with the octave flag show both BPM values. | Should | A seeded track analysed at 87 BPM with the octave flag set shows 87 and 174 on its track page and in browse lists. | plan.md § 8 |
| FR-049 | Effective genre and BPM are the uploader override when present, otherwise the active analysis. | Must | A track whose BPM was overridden from 87 to 174 is counted in the 160+ bucket and matches a search filter of 170-180 BPM. | plan.md § 8, #22, #23 |
| FR-125 | The uploader can say a track has no style, so neither a corrected nor the analysed style is shown, searched or browsed, and can take that back. | Should | After `PUT /tracks/{id}/overrides` with `no_style: true` a track analysed as K-pop has a null effective style, keeps `analysis.top_style`, no longer matches `style=K-pop` in browse or search and leaves that style's count on `GET /genres`; sending a `style` afterwards shows that style again, and `no_style` together with a `style` string answers 422. | #166, D-099 |

## Search

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-050 | `GET /search` finds published tracks by title, artist display name and tags. | Must | On seed data, queries for a known title, a known artist and a known tag each return the matching track. | plan.md § 8, D-020, #22 |
| FR-051 | Search tolerates typos through trigram similarity. | Must | On seed data the query `tehcno` returns tracks tagged or titled `techno`. | plan.md § 8, D-020, #22 |
| FR-052 | Search filters by genre, style, BPM range and key, and sorts by relevance, new or popular. | Must | Every result of a filtered query on seed data matches all requested filters exactly. | plan.md § 8, D-020, #22 |
| FR-053 | Search, browse, feed and lists return only published, visible content from users who are not blocked. | Must | An unpublished track, a private track, a removed track and a track by a blocked user are all absent from the affected user's search results. | plan.md § 8, § 10, #26 |
| FR-054 | Search returns matching users by display name in a separate section. | Should | A query for a seeded user's display name with one typo returns that user in the users section of the response. | #22 |

## Recommendations

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-055 | "More like this" returns nearest neighbours of a track on the active embedding, diversified with MMR, with at most 2 tracks per uploader in the top 10. | Must | On seed data `GET /tracks/{id}/similar` never returns an unpublished track, a blocked user's track or the caller's own track, and no uploader has more than 2 of the first 10 results. | plan.md § 9, D-021, #24 |
| FR-056 | New users pick at least 3 genres at onboarding to solve cold start. | Must | `PUT /me/onboarding-genres` with fewer than 3 genres is refused, and with 3 or more stores them in `onboarding_genres`. | plan.md § 9, #25 |
| FR-057 | Each user has a taste vector: the recency-weighted mean of embeddings of liked (weight 3), completed (1) and skipped (-0.5) tracks, refreshed after event batches and nightly. | Must | A unit test computes the expected vector for a known history, and the user's `user_taste` row changes after a new like is processed. | plan.md § 9, D-021, #25 |
| FR-058 | "For you" blends taste-vector neighbours, new uploads of followed users and popular tracks in onboarding genres, excluding recently played tracks. | Must | A new user with onboarding genres gets 20 recommendations, none of them recently played or by a blocked user. | plan.md § 9, D-021, #25 |
| FR-059 | "Because you listened to X" shows neighbours of recently completed tracks. | Must | After a user completes track X, `GET /me/recommendations` with shelf `because_you_listened` returns tracks similar to X labelled with X. | plan.md § 9, D-021, #25 |
| FR-060 | Recommendation impressions and clicks are logged per shelf. | Must | Showing a shelf writes `rec_impressions` rows with shelf, position and track, and a play started from it sends listen events with source `recs:<shelf>`. | plan.md § 9, D-021, #25, #33 |
| FR-061 | An offline evaluation compares hit-rate@10 on held-out listens with a popularity baseline in CI. | Should | `python -m watify.recs.evaluate` on synthetic sessions prints both hit-rates and the recommender's value is above the baseline. | plan.md § 9, D-021, #25 |
| FR-062 | Collaborative filtering (implicit ALS) as a hybrid signal. | Won't | No ALS model runs in the MVP; it is reconsidered at about 50k listen events. | plan.md § 9, D-021 |

## Likes and listen history

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-063 | Users like and unlike tracks and list their likes. | Must | After `PUT /tracks/{id}/like` the track appears in `GET /me/likes`, and after `DELETE /tracks/{id}/like` it does not. | plan.md § 7, #18 |
| FR-064 | Clients send a `start` and an `end` event per play, each with position, source and a client event id; `end` carries listened ms and is sent on completion, skip, stop or app close. No periodic progress events. | Must | `POST /listens` stores each event once, and resending the same events adds no rows; a `start` without an `end` after 24 hours is closed by the nightly job. | plan.md § 7, D-021, #18 |
| FR-108 | Raw listen events older than 180 days roll up into a daily per-user-per-track aggregate and are then deleted. | Should | After the nightly job runs over seeded events dated 181 days ago, `listen_daily` holds their per-day totals and no raw `listen_events` row older than 180 days remains; taste and stats computed from the aggregate match the raw values. | plan.md § 7, D-006, #18 |
| FR-065 | A play counts only when at least 30 seconds were listened, and `track_stats` is updated by a job. | Must | After the stats job runs, a 29-second listen leaves the play count unchanged and a 30-second listen increments it by one. | plan.md § 7, #18 |
| FR-110 | Users see their own listening history, newest first: one entry per started listen, repeats of a track in a row as one, for the last 180 days. | Should | `GET /me/history` lists another user's listens never, a hidden track never, and three starts of one track in a row once, at the latest; a cursor stays valid while new listens arrive. | #112, D-069 |

## Playlists

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-066 | Users create, rename and delete playlists that are public or private. | Must | API tests create a private playlist, rename it and delete it, and another user cannot read it while it is private. | plan.md § 7, #19 |
| FR-067 | Users add, remove and reorder playlist tracks, keeping positions contiguous. | Must | After add, remove and `POST /playlists/{id}/reorder` calls, the playlist's positions form a gap-free sequence without duplicates. | plan.md § 7, #19 |
| FR-068 | A playlist's cover is built from the covers of its first tracks. | Could | An API test reads a playlist's `covers`: its first three tracks in order, without those hidden from the caller; a web test draws them on the three sheets and an Android test reads them. | plan.md § 7, D-097, #170 |
| FR-069 | Blocked users do not see each other's playlists. | Must | When A blocks B, B cannot read A's public playlists and A's playlist lists omit B's playlists. | plan.md § 7, #19 |
| FR-119 | Owners make a playlist unlisted, reorder its tracks by dragging or with move controls, and share its link, which opens the playlist on the web or in the Android app. | Should | An API test opens an unlisted playlist by id as another user and does not find it in their playlist list; web and Android tests move a track and build the shared link; an Android test maps the link to the playlist screen. | #115, D-087 |

## Follows and feed

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-070 | Users follow and unfollow other users and see follower and following lists. | Must | After `PUT /users/{id}/follow` the target's followers list and the caller's following list include each other, and after `DELETE /users/{id}/follow` neither does. | plan.md § 7, #20 |
| FR-071 | A feed shows followed users' newly published tracks, newest first, with keyset pagination. | Must | `GET /me/feed` returns followed users' published tracks ordered by `published_at` descending, excludes blocked users, and paging through its cursors returns each track once. | plan.md § 7, #20 |
| FR-072 | Direct messaging between users. | Won't | The MVP API has no messaging endpoints. | plan.md (Not in the MVP) |

## Comments

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-073 | Users comment on tracks after accepting the terms, with one level of replies. | Must | A reply with `parent_id` of a top-level comment is stored, while a reply to a reply and a comment from a user without terms acceptance are refused. | plan.md § 7, D-029, #21 |
| FR-074 | Authors edit and delete their own comments, and track owners delete comments on their tracks. | Must | `PATCH /comments/{id}` and `DELETE /comments/{id}` succeed for the author, `DELETE` succeeds for the track owner, and both are refused with 403 for anyone else. | plan.md § 7, #21 |
| FR-075 | A configurable word filter rejects comments that contain listed words. | Must | Posting a comment that contains a listed word returns a problem+json 4xx and stores nothing. | plan.md § 7, D-029, #21 |
| FR-076 | Comment posting is rate-limited per user. | Must | Exceeding the configured comment limit returns HTTP 429. | plan.md § 7, #21 |

## Reporting, blocking and moderation

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-077 | Users report a track, comment, public playlist or user profile with a reason (copyright, abuse, spam, other) and details. | Must | `POST /reports` creates a report for each of the four target kinds that then appears in `GET /admin/moderation`. | plan.md § 10, D-029, #26 |
| FR-078 | Users block and unblock other users, and a block hides content in both directions. | Must | After A blocks B, neither sees the other's tracks, comments or playlists in feed, search, comments, playlists or recommendations. | plan.md § 7, § 10, D-029, #26 |
| FR-079 | Admins work one moderation queue of open reports and held-for-review tracks (with duplicate evidence when there is any; since D-062 nothing holds a track automatically). | Must | A held track and a new report both appear in `GET /admin/moderation`, the held track with its matched track id. | plan.md § 10, D-019, #26, #34 |
| FR-080 | Admins remove and restore tracks, comments and playlists, clear a profile's bio and avatar, warn, ban and uphold copyright strikes, and every action is written to the audit log. | Must | Each action sent to `POST /admin/moderation/{id}/actions` changes the target's state and adds one `audit_log` row naming the admin; a removed playlist disappears from every read path and a restored one comes back; a cleared profile shows no bio or avatar and has `profile_cleared_at` set. | plan.md § 10, D-029, #26 |
| FR-081 | Three upheld copyright strikes ban the user from uploading. | Must | After the third upheld strike the user's `POST /tracks` is refused. | plan.md § 10, D-029, #26 |
| FR-082 | Removed content disappears from every read path. | Must | A removed track no longer appears in search, browse, feed, playlists or recommendations, and its stream endpoint returns no URL. | plan.md § 10, #26 |
| FR-114 | Admins find a user by display name or exact email and can act without a report. | Must | Directory reads are admin-only and write `admin.view_user`. The detail shows account status, track counts, reports and actions. | D-083, #116 |
| FR-115 | Admins suspend an account for a fixed period with an optional reason. | Must | A seven-day suspension shows the reason and deadline after password verification. Sign-in lifts an expired suspension, and the daily job lifts expired suspensions for users who have not signed in. | D-083, #116 |
| FR-116 | Users review blocks and report outcomes in web Settings. | Must | The user unblocks an account from Settings and sees whether a report was resolved, with its label hidden when the content is no longer visible. | D-083, #116 |

## Legal and consent

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-083 | The app serves the terms of use, privacy policy and copyright and takedown policy, each versioned, with the owner-approved contact address. | Must | `GET /legal/{doc}` returns the current version and text of each of the three documents, and the takedown policy shows the contact email approved in #28. | plan.md § 10, D-029, #27, #28 |
| FR-084 | Acceptance is stored per user and terms version, and a new version requires re-acceptance before posting. | Must | After the terms version is raised, a user who accepted only the old version is refused upload and comment until they accept the new one. | plan.md § 10, D-029, #27 |
| FR-085 | The licensing review closes before Watify opens beyond the team or earns money. | Must | The decisions log holds the review row from #29 before any invitation outside the team is sent. | plan.md § 10, D-005, D-007, #29, #53 |
| FR-086 | Monetisation. | Won't | No payment, subscription or advertising feature exists in the MVP. | plan.md (Not in the MVP), D-005 |

## Interface languages

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-123 | Watify supports English, Polish, French, German and Spanish on the web, on Android and in account emails. | Must | Users can pick each language on both clients. The account choice follows them across clients. A visitor sees their supported browser or phone language, with English as the final fallback. Verification, password reset and email change messages use the account language when set. Legal texts and genre and style names stay English. | D-091, #117 |

## Web client

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-087 | The web app reaches the API only through the same-origin `/api/*` proxy. | Must | In the browser's network log every API call goes to `/api/...` on the Pages origin and none goes to the Fly hostname. | plan.md § 11, D-023, #30 |
| FR-088 | The web app keeps the access token in memory and refreshes it silently on load and after a 401. | Must | Reloading the page while logged in restores the session through `POST /api/auth/refresh` without asking for credentials. | D-022, #30 |
| FR-089 | One audio element in the root layout keeps playing across navigation, with a queue that supports play, pause, seek, next, previous, shuffle and repeat. | Must | A Playwright test starts a track, navigates across three pages while playback continues, and uses next and previous on the queue. | plan.md § 11, D-024, #31 |
| FR-090 | The player exposes Media Session metadata and actions, keyboard shortcuts and a canvas waveform with click-to-seek. | Should | With a track playing, `navigator.mediaSession.metadata` holds its title, and clicking the middle of the waveform moves playback to about half the duration. | plan.md § 11, D-024, #31 |
| FR-091 | The web player sends a `start` event when playback starts and an `end` event on completion, skip or stop, using `sendBeacon` on page hide. | Must | During a Playwright test the API receives one `start` and one `end` per play, and hiding the page mid-play delivers the `end` with the listened time so far. | plan.md § 11, #31 |
| FR-092 | The upload screen shows upload progress, processing status and analysis results with correction controls. | Must | A Playwright test uploads a fixture with title and cover, sees progress, waits for `ready`, sees BPM, key and genre, and corrects genre and BPM. | plan.md § 11, #32 |
| FR-093 | Discovery screens cover home shelves with onboarding, search with filters and a tempo slider (±10 BPM, D-067), genre and BPM browse, track, profile and library pages. | Must | A Playwright journey searches, filters by BPM range, opens a track, sees More like this, likes it, adds it to a playlist, follows its uploader and sees that uploader's next upload in the feed. | plan.md § 11, #33 |
| FR-094 | Settings, report and block dialogs, the admin moderation queue, legal pages and the public deletion page exist on the web. | Must | Playwright tests change the password, report a comment, remove it as an admin, block a user, and delete an account from settings and from the public page. | plan.md § 11, D-029, #34 |

## Android client

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-095 | Android users register and log in with email and with Google, and tokens are stored encrypted. | Must | On an emulator a user registers and logs in by email and by Google, and the DataStore file holds no plaintext token. | plan.md § 12, D-022, D-025, #35 |
| FR-096 | Playback continues in the background with notification and lock-screen controls, handles audio focus and pauses when headphones disconnect. | Must | On an emulator playback continues for 10 minutes with the screen off and the app in the background, notification and lock-screen controls work, and a headphone disconnect pauses playback. | plan.md § 12, D-025, #36 |
| FR-097 | Streamed audio is cached in a bounded LRU cache. | Should | Replaying a track that was fully played in the same session issues no new network request for the cached bytes. | plan.md § 12, D-025, #36 |
| FR-098 | Android uploads a picked file in a background WorkManager job with a progress notification and retries. | Must | A test picks a fixture, uploads it in the background with a progress notification until the track is `ready`, and a killed upload is retried. | plan.md § 12, D-017, #37 |
| FR-099 | Android sends listen events (`start`, `end`) through ordinary, non-foreground WorkManager work. | Must | Listen events from an emulator session, including one made offline, arrive at `POST /listens` with unique client event ids, and no foreground notification is shown for them. | plan.md § 12, D-025, #36 |
| FR-100 | The app asks for `POST_NOTIFICATIONS` in context rather than at first launch. | Must | On Android 13 or later the permission prompt does not appear at first launch and appears when a notification-showing feature is first used. | plan.md § 12, D-025, #36 |
| FR-101 | Android screens mirror the web: home, search with filters, browse, track detail, library, profile, upload, settings with in-app deletion, report and block. | Must | A Maestro journey searches, filters by BPM, opens a track, sees More like this, likes it, adds it to a playlist, follows the uploader, reports and blocks a user and deletes the account in-app. | plan.md § 12, D-029, #38 |
| FR-102 | iOS app, Android Auto and offline downloads. | Won't | The MVP ships no iOS build, no `MediaLibraryService` and no download feature; iOS later also needs Sign in with Apple. | plan.md (Not in the MVP), D-004, D-010 |

## Administration

| ID | Requirement | Priority | Acceptance criteria | Source |
|---|---|---|---|---|
| FR-103 | Admin endpoints require the admin role. | Must | Every `/admin/*` request from a signed-in non-admin user returns 403. | plan.md § 10, #26 |
| FR-109 | The first admin comes only from `python -m watify.admin promote <email>`. Active admins can manage later assignments through the role endpoint. | Must | With no admins, the role endpoint answers 401 to anonymous callers and 403 to signed-in users. The CLI bootstraps the first admin and both paths audit promotions. Self-demotion is refused, and concurrent mutual demotion leaves an active admin. | plan.md § 10, D-029, D-083, #26, #116 |
| FR-104 | Jobs that fail after their retry limit end in `failed`, and an admin can retry them. | Must | A job that fails beyond its maximum attempts is listed as `failed` for an admin, and the retry action runs it again. | plan.md § 2, D-015, #5 |
| FR-105 | Periodic jobs are enqueued by a scheduled GitHub Actions call to `POST /internal/cron` with a shared secret. | Must | A call with a wrong secret is refused and enqueues nothing, and a call with the right secret enqueues the periodic jobs and wakes the worker. | plan.md § 2, D-015, #5 |
| FR-106 | Admins start a resumable, idempotent analysis backfill for a new analyzer version. | Should | Interrupting `backfill_analysis(version, batch_size)` and starting it again ends with exactly one row per track for the new version. | plan.md § 5, #13 |

## Open questions

Not decided in the inputs; each is listed in `results/docs-writer.md` too.

1. Can an unverified account log in, or only after verification? `plan.md § 6` lists "verification email → login" but no issue states the rule.
2. Owners cannot delete a single track once its upload has ended: no issue defines it. Editing is answered by D-075; deleting and changing the cover by D-088 (#122).
3. Whether a password change or email change revokes the user's other refresh tokens.
4. What "completed" means for the taste vector (D-021 weight 1): a completion percentage threshold is not set. The recency weighting (half-life) is not set either.
5. Issue #24's `Done when` says similar tracks are "ordered by embedding distance", while `plan.md § 9` and D-021 re-rank with MMR, which changes that order. FR-055 tests the filters and the uploader cap, not the order.
6. "Not own" in "More like this" (`plan.md § 9`) is read here as "not the caller's own tracks".
7. What happens to an upload whose 15-minute presigned URL expired before the client finished (#9 lists it as a rejected path): new draft or re-issued URL. Answered by D-075: a re-issued URL for the same draft.
8. Whether the data export (FR-020) also includes listen history and the user's audio files. Answered by D-059 (accepted 2026-12-07): the export includes the listening history (listen events and the daily roll-up) and excludes the audio files.
9. How the "Non-Music" Discogs heading is treated in browse (shown, hidden or held for review).
10. Numeric rate limits, the word-filter list and who maintains it.
