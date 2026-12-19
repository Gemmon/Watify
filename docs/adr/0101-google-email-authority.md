# D-101. Google sign-in matches by email only when Google runs the mailbox

- Status: accepted
- Date: 2026-12-19
- Decided by: the owner, 2026-12-19, after an automated security review of PR #176
- Log: [decisions log](../decisions-log.md)
- Amends: D-010 and D-100 (which account a Google sign-in links to, takes over or creates)

## Context

D-010 links a Google identity to the Watify account with the same email when that email is verified, and takes the account over when it is not (D-100 kept the takeover). Both rules trust Google's `email_verified` claim. Google sets it to `true` for any address a Google account was created with once the address was confirmed, including addresses on domains Google does not run. Whoever confirmed it then may not control it now: an ex-employee whose company mailbox is gone, or anyone who registers an expired domain. Such a person could sign in with Google and be linked to, or take over, the Watify account of the address's current owner. Google's guidance is to trust the email only where Google is authoritative for it.

## Decision

- **Google is authoritative for an address** when its domain is `gmail.com` or `googlemail.com`, or when the ID token's `hd` claim (the Google Workspace domain of the account) equals the email's domain. Both comparisons ignore case.
- **A Google identity that is already linked** (its `sub` is in `auth_identities`) signs in its account as before, whatever its email says now: it is matched by `sub`, never by email.
- **Otherwise, when Google is not authoritative for the email, the sign-in is refused**: no link to an existing account, no takeover and no new account. The API answers 403 `google-email-not-authoritative` (the web callback redirects to `/login?google_error=email_not_authoritative`) with one generic message telling the person to sign up or sign in with email and password, the same whether or not a Watify account has that email.
- **When Google is authoritative**, D-010 and D-100 apply unchanged: link a verified account, take over an unverified one, create one when none has the email.
- The order is: banned identity (D-029), then the `sub` link, then authority, then the email lookup. The authority check runs inside `google_sign_in` for both the web callback and Android's `POST /auth/google/token`, before any write.

## Reason

- For Gmail and for a Workspace domain named in `hd`, Google runs the mailbox, so its word on the address is current; for any other address `email_verified` only says the address worked once.
- Refusing a new account too, not only the link and the takeover, keeps one simple rule: a non-authoritative address never decides anything. A new account under such an address would block its real owner from registering it later.
- One answer for every non-authoritative address leaks nothing about which emails have accounts.
- A `sub` already linked was linked by its account's owner (or before this rule, by D-010); matching it by `sub` keeps those people signed in and never looks at the email.

## Alternatives considered

- Keep trusting `email_verified` for every domain: the takeover described under Context stays open.
- Refuse only the link and the takeover, but create a new account: the address would then be held by someone who may not own it.
- Ask for an email confirmation before linking a non-authoritative address: another email flow to build and test for a case most of the team (Gmail users) never meets; email and password sign-up already covers it.
- Keep a list of other providers' domains: Google is the only provider here, and no list can tell which non-Google domains Google still speaks for.

## Consequences

- People whose Google account uses a non-Gmail, non-Workspace address (a Google account made with another provider's email) cannot sign in with Google until their identity is linked; they sign up or sign in with email and password instead. No in-app linking exists yet, so for them Google sign-in is off in practice.
- Identities linked before this rule keep working, whatever their email.
- Workspace accounts work when their email is on the Workspace domain itself; an alias on another domain does not.
- The clients show their own message for the new problem: the web per `google_error` code, Android per problem type (N2, S16).

## Sources

- PR #176 (automated security review), #15
- [D-010](0010-sign-in-methods.md), [D-100](0100-google-sign-in-rollout.md), [D-029](0029-moderation-baseline.md)
- Google Identity, "Authenticate with a backend server" and OpenID Connect docs: use `hd` and Gmail to decide whether the email can be trusted
