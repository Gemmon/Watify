# Access token signing keys

Access tokens are HS256 JWTs with a `kid` header, valid 15 minutes (D-022, #14). The keys live only in the environment of the API (D-006): never in the repository, an issue or a chat.

| Variable | Value |
|---|---|
| `JWT_SIGNING_KEYS` | JSON map of key id to key, for example `{"2026-12":"<random>"}`. Every key is at least 32 bytes. |
| `JWT_ACTIVE_KID` | The key id that signs new tokens. Optional with one key, required with several. |

The API verifies a token with whichever listed key its `kid` names, and signs new tokens with the active key. Local and test runs fall back to a built-in dev key when `JWT_SIGNING_KEYS` is empty; production never does, and answers 503 on sign-in until the variable is set.

Make a key:

```sh
python -c "import secrets; print(secrets.token_urlsafe(48))"
```

## Rotate a key

Nobody is signed out: refresh tokens are opaque database rows, not JWTs, so they survive any key change, and an access token lives 15 minutes.

1. Add the new key next to the old one and keep signing with the old one: `JWT_SIGNING_KEYS={"2026-12":"<old>","2027-03":"<new>"}`, `JWT_ACTIVE_KID=2026-12`. Deploy.
2. Switch signing to the new key: `JWT_ACTIVE_KID=2027-03`. Deploy.
3. After at least 15 minutes, remove the old key: `JWT_SIGNING_KEYS={"2027-03":"<new>"}`, and unset `JWT_ACTIVE_KID` (or leave it). Deploy.

With one API machine, steps 1 and 2 can be one deploy. If a key leaked, skip the wait: deploy with only the new key. Every access token signed with the old key stops working at once, and clients get a new one with their refresh token.

On Fly, set the values with `fly secrets set --app watify-api JWT_SIGNING_KEYS='...' JWT_ACTIVE_KID=...`; Fly restarts the API with them. The owner setup is in [ci-cd.md](ci-cd.md).
