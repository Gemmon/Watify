# Product vision

Why Watify exists, who it is for, what the MVP includes and leaves out, how the closed beta is judged, and the journeys the MVP must support end to end. Sources: [plan.md](../../plan.md) ("Goal and scope", § 5 to § 12), D-001, D-005, D-006, D-009, D-010 and D-029 in [the decisions log](../decisions-log.md), and [the approved issues](../plan/issues.md). Detailed requirements: [functional](../requirements/functional.md) and [non-functional](../requirements/non-functional.md).

- Status: initial version, 2026-11-22.

## Problem

The plan's goal is that people upload music, stream it on the web and on Android, find it by genre, BPM and text, and get recommendations based on their taste and previous listens ([plan.md](../../plan.md), "Goal and scope"). The problem behind it: a new track from an unknown uploader has no plays, likes or tags yet, so lists ranked by popularity or upload date hide it, and a listener looking for "something at 120-130 BPM that sounds like this one" needs tempo and sound to be searchable. Watify makes every upload findable by its sound as soon as it is processed: each track is analysed automatically for genre, style, BPM, key and loudness, and recommendations come from audio similarity, so a track with zero plays can still be recommended (D-005, D-021). The inputs contain no market research; this framing follows from the plan's goal and D-021's reason ("content embeddings solve cold start for new tracks immediately").

## Target users

A small, invited closed beta: under 1,000 users and 10,000 tracks (D-001), on the web and on Android (D-003, D-004). Watify is non-commercial while it uses the Essentia models (D-005).

## Personas

| Persona | Who | Wants | Watify gives them | Main requirements |
|---|---|---|---|---|
| Lena, listener | Listens on her phone on the way to work and on a laptop at home; likes electronic music and discovering new artists | Music that sounds like what she likes, playback that keeps going with the screen off, a way to keep favourites | "For you", "More like this", "Because you listened to X", likes, playlists, background playback on Android, a web player that never stops on navigation | FR-055 to FR-059, FR-063, FR-066, FR-089, FR-096 |
| Kai, uploader | Produces tracks at home and DJs at small events; wants listeners and feedback | Upload once and be found by people who like that sound; correct the analysis when it is wrong | Direct upload with progress, automatic BPM, key, genre and style, ×2 and ÷2 BPM fixes, followers and a feed, comments | FR-021 to FR-032, FR-037 to FR-043, FR-070, FR-073 |
| Rui, moderator and admin | A team member with the admin role who checks the queue a few times a week | See what needs a decision with the evidence, act quickly, keep a record | One moderation queue with reports and held uploads (duplicate evidence), remove, restore, warn, ban, strikes, audit log | FR-077 to FR-082, FR-103, FR-104 |
| Dev, team member | A developer joining the small team, working with AI coding agents on issues | One command to run everything, clear decisions, issues with "Done when", free hosting with visible limits | Native commands with no local Docker and CI that deploys on every green push to main, ADRs and the decisions log, the issue split, budget checks and runbooks | NFR-024, NFR-035 to NFR-039, D-031, [AGENTS.md](../../AGENTS.md) |

## Value proposition

- **For listeners:** find music by sound (genre, style, BPM range, key) and get recommendations that work from the first listen, because they rest on audio embeddings rather than on other people's plays (D-021).
- **For uploaders:** a new track is analysed, grouped and recommendable as soon as it is processed, with no tagging work beyond a title; wrong analysis is fixed with one tap (plan.md § 5).
- **For the team:** runs at $0 on free tiers with visible limits and a rehearsed move to one small VPS (D-006).

## MVP scope

| In the MVP (D-009, D-010, D-029) | Plan section |
|---|---|
| Accounts with email and password and with Google | § 6 |
| Upload with automatic transcoding and loudness normalisation | § 4 |
| Streaming playback on the web and Android, background playback on Android | § 4, § 11, § 12 |
| Automatic genre, style, BPM and key analysis with uploader corrections | § 5 |
| Browse by genre and BPM, and text search with typo tolerance and filters | § 8 |
| "More like this", "For you" and "Because you listened to X" | § 9 |
| Likes, playlists, follows with a new-uploads feed, comments | § 7 |
| Reporting, blocking, moderation queue, strikes, terms, privacy and takedown policies | § 10 |
| Account deletion (in-app and web) and data export | § 6 |

## Non-goals for the MVP

From `plan.md` ("Not in the MVP"):

- iOS app (later; needs Sign in with Apple, D-010).
- Offline downloads.
- HLS or adaptive streaming (D-018).
- Monetisation of any kind (D-005).
- Collaborative-filtering recommender (added at about 50k listen events, D-021).
- Android Auto.
- Messaging between users.
- Server-rendered public pages and SEO (D-003).

## Success metrics for the closed beta

The inputs do not set product targets such as user counts or retention. The metrics below are the ones the plan and issues already make measurable; "open" means the target still needs an owner decision.

| Metric | Target | Measured by | Source |
|---|---|---|---|
| Launch checklist complete | Every item ticked | #53 | plan.md § 15 |
| Recommendation quality | hit-rate@10 above the popularity baseline | `python -m watify.recs.evaluate` | plan.md § 9, #25 |
| Shelf engagement | Impressions and clicks logged per shelf; click-through target open | `rec_impressions` and listen `source` | D-021, #25 |
| Search latency | p95 under 200 ms on 10,000 tracks | Benchmark | plan.md § 8, #22 |
| "More like this" latency | p95 under 100 ms on 10,000 tracks | Benchmark | plan.md § 9, #24 |
| Hosting cost | $0, no threshold crossed (Neon 800 MB and 80 hours, R2 8 GB, Fly $5) | Weekly budget workflow | D-006, #50 |
| Analysis correction rate | Share of tracks whose genre or BPM uploaders override; target open | `track_overrides` versus published tracks | plan.md § 5 |
| Moderation response time | Named moderator and a stated response time; value open | #53 checklist | D-029, #53 |
| Backups | One successful restore drill before launch, then monthly | Drill log | D-028, #51 |
| Beta size | Number of invited users; target open (under 1,000 by design) | Owner | D-001, #53 |

## Key user journeys

### 1. Sign up with email and verify (web)

1. Lena opens the web app and chooses "Register".
2. She enters email and password and accepts the terms of use (FR-001).
3. The API sends a verification email; she follows the link within 24 hours (FR-002).
4. She logs in; the refresh cookie keeps her signed in across reloads (FR-003, FR-088).
5. Onboarding asks for at least 3 genres; she picks Electronic, Jazz and Hip Hop (FR-056).
6. Home shows "For you" built from popular tracks in those genres (FR-058).

### 2. Sign in with Google on Android

1. Lena installs the app from the internal testing track.
2. She taps "Sign in with Google"; Credential Manager shows her Google account (FR-011).
3. Her verified Google email matches her web account, so the identity links to it (FR-012).
4. Tokens are stored encrypted on the device (FR-095).

### 3. Upload a track and fix its analysis (web)

1. Kai opens "Upload", accepts the current terms if he has not yet (FR-022).
2. He picks a WAV file, enters title, tags and a cover; the browser uploads straight to storage with a progress bar (FR-021, FR-092).
3. The app calls `complete`; the status moves to processing (FR-023).
4. The worker validates, normalises to -14 LUFS, transcodes, draws peaks and analyses the track (FR-026 to FR-028, FR-037).
5. The results panel shows 87 BPM with the octave flag, key A minor and Electronic / House; Kai presses ×2 to set 174 BPM and keeps the genre (FR-043, FR-048).
6. He publishes the track; it shows in his followers' feeds (FR-032, FR-071).

### 4. Listen and discover with "More like this" (web)

1. Lena opens a track page and presses play; the waveform shows progress (FR-089, FR-090).
2. She browses to other pages; playback continues (FR-089).
3. "More like this" on the track page lists similar tracks from different uploaders (FR-055).
4. She likes one and adds it to a playlist (FR-063, FR-067).
5. Her listens and likes update her taste vector; later "Because you listened to X" appears on home (FR-057, FR-059).

### 5. Browse by genre and BPM

1. A DJ looking for a set opens Browse, picks Electronic and the 120-139 BPM bucket (FR-045 to FR-047).
2. Tracks with an octave flag show both values (FR-048).
3. She sorts by new, then by popular (FR-046).

### 6. Search with a typo and filters

1. Lena types `tehcno` in search (FR-051).
2. Techno tracks appear; she narrows the BPM range with the slider and picks a key (FR-052, FR-093).
3. The users section shows an uploader whose name matches (FR-054).

### 7. Follow an uploader and read the feed (Android)

1. Lena opens Kai's profile from a track and taps Follow (FR-070).
2. When Kai publishes a new track it appears at the top of her feed (FR-071).
3. She plays it with the screen off; lock-screen controls work and unplugging headphones pauses it (FR-096).

### 8. Comment, report and block

1. Lena comments on a track and replies to another comment (FR-073).
2. A user posts abusive replies; she reports the comment with reason "abuse" (FR-077).
3. She blocks the user; from now on neither sees the other's content anywhere (FR-078).

### 9. Moderate a report and a held upload

1. Rui opens the moderation queue: one abuse report and one upload held as a duplicate with the matched track (FR-079).
2. He removes the abusive comment; the action lands in the audit log (FR-080).
3. He compares the held upload with the matched track, confirms a re-upload of someone else's work and upholds a copyright strike (FR-080).
4. On a third upheld strike the user can no longer upload (FR-081).

### 10. Export data and delete the account

1. Kai opens Settings and downloads his data export as JSON (FR-020).
2. He chooses "Delete account" and re-enters his password (FR-017).
3. His tracks, comments, playlists, likes and follows are removed, his listen history is anonymised, and his storage objects are deleted (FR-018).
4. Someone without the app can do the same from the public deletion page (FR-019).

## Open questions

- No product-level beta targets (number of invitees, weekly active listeners, uploads per week, retention) are decided.
- No target for shelf click-through or for the analysis correction rate.
- The moderation response time is required by the launch checklist (#53) but its value is not decided.
