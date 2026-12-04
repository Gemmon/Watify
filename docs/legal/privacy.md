# Watify privacy policy

> **DRAFT. Not legal advice. Pending owner approval (#28).** Text in [square brackets] is a placeholder the owner fills in or confirms. Nothing here is in force until #28 is closed.

Version: `2026-12-04-draft`

## 1. Who is responsible

[OPERATOR NAME], [OPERATOR ADDRESS, EU MEMBER STATE] ("we") is the controller of your personal data for Watify, a free, non-commercial music sharing service in closed beta. Contact for privacy questions, access, deletion and complaints: [CONTACT EMAIL].

## 2. What we collect, why, and on what basis

| Data | Why | Legal basis (GDPR) |
|---|---|---|
| Email address, password (stored only as a salted argon2id hash), display name, role | Create and secure your account, send verification and password-reset emails | Contract (Art. 6(1)(b)) |
| Google account id and email, if you sign in with Google | Sign you in without a password | Contract |
| Which terms version you accepted and when | Prove you accepted the terms | Legal obligation and legitimate interest (Art. 6(1)(c), (f)) |
| Profile: avatar, bio | Show your profile to others | Contract |
| Your content: tracks (audio, title, artist, tags, cover), playlists, likes, follows, comments | Run the service | Contract |
| Results of audio analysis (genre, tempo, a numeric "embedding" of how the track sounds) and a file fingerprint | Group, search and recommend music; spot duplicates and known recordings | Legitimate interest (Art. 6(1)(f)): running the service and protecting rights holders |
| Listening events (which track, when, how long, where in the app) and a taste profile derived from them | Recommendations, play counts | Legitimate interest. You can object by writing to us |
| Reports, blocks, moderation actions, strikes | Keep the service safe and respond to copyright complaints | Legitimate interest and legal obligation |
| IP address, device and error information in server logs, rate-limit counters, error reports | Security, abuse prevention, fixing bugs | Legitimate interest |
| A cookie holding your sign-in session (web only; strictly necessary) | Keep you signed in | Strictly necessary; no consent needed |

We do not run ads, we do not sell personal data and we do not use tracking or analytics cookies.

## 3. Who else handles your data (processors and recipients)

We use these providers to run Watify. Each acts on our instructions, and some may process data outside the EU under the safeguards they offer (such as standard contractual clauses). [OWNER TO CONFIRM each provider's data-processing terms and region before approval.]

| Provider | What it does for us | Data involved |
|---|---|---|
| Cloudflare | Hosts the website, serves and proxies requests, stores audio and images (R2) | Everything you upload, IP addresses, requests |
| Neon | Hosts the database | All account and service data |
| Fly.io | Runs the API and background workers | All data the service processes, logs |
| Sentry | Collects error reports | Technical error data; we configure it to leave out personal data where we can |
| [EMAIL PROVIDER] | Sends verification and password-reset emails | Your email address and the message |
| Google | Sign-in with Google, if you choose it | Google account id and email |
| AcoustID (MusicBrainz) | Checks whether an uploaded recording matches a known release | An audio fingerprint, not your identity |
| GitHub | Runs our automated tests and stores nightly database backups | Database backups [OWNER TO CONFIRM they are encrypted] |

Other users see your display name, avatar, bio, public tracks, playlists, likes and comments. We give data to authorities only when the law requires it.

## 4. How long we keep data

- Account, profile and content: until you delete them or your account.
- Email verification and reset tokens: 24 hours at most; refresh (sign-in) tokens: 30 days.
- Unfinished uploads and drafts: 24 hours. Original uploaded files: [7] days after upload; the streaming copy stays while the track exists.
- Listening events: [180] days, then rolled up into daily counts and the detailed rows deleted.
- Database backups: 14 days. Data you delete can remain in backups until they expire, so it is gone from all backups 14 days after deletion.
- Server logs: [LOG RETENTION, to be set by the owner].
- Moderation records and strikes: as long as needed to enforce the repeat-infringer rule [OWNER TO CONFIRM period].

## 5. Deleting your account and exporting your data

- **Delete.** Delete your account in the app or on the public deletion page. We remove your profile, tracks, playlists, likes, follows and comments, and the stored files. Your listening events are kept only after we irreversibly anonymise them (the link to you is removed), because they feed aggregate statistics.
- **Ban list.** If your account had an upheld copyright strike or a ban, we keep a one-way SHA-256 hash of your normalised email address, with the reason and strike count, so the ban cannot be avoided by signing up again. The hash is not your email address, but it is still personal data; our basis is our legitimate interest in enforcing the terms and protecting rights holders.
- **Export.** You can download your personal data as a JSON file (profile, track metadata, likes, playlists, follows, comments) from your settings.

## 6. Your rights

Under the GDPR you may ask us for access, correction, deletion, restriction, a portable copy of your data, and you may object to processing based on legitimate interest. Most of this you can do in the app. For the rest, or to withdraw a choice, write to [CONTACT EMAIL]; we answer within one month. You may complain to your data protection authority: [SUPERVISORY AUTHORITY OF THE OPERATOR'S MEMBER STATE].

## 7. Children

Watify is not meant for people under [MINIMUM AGE]. If we learn that such a person has an account, we delete it.

## 8. Security

Passwords are stored as argon2id hashes, connections use TLS, access tokens are short-lived, and refresh tokens rotate. No system is perfectly secure. If a breach puts you at risk we will tell you and the authority as the law requires.

## 9. Changes

When we change this policy we publish a new version; for material changes we ask you to accept the terms again.
