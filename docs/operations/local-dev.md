# Local development without Docker

No Docker on developer machines (D-031). You run the API and the web client natively against a personal Neon branch; CI runs everything that needs service containers or image builds. Works on Windows (Git Bash), macOS and Linux.

## What you need once

- `uv` (Python 3.14 is fetched by uv), Node.js 22 or newer (pnpm runs through `corepack pnpm`), and the Neon CLI (`neon`), signed in to the team's Neon project (ask the owner to invite you; setup is in [CI/CD setup](ci-cd.md) and [Deployment](deployment.md)).
- A clean clone: `git clone` the repo, then `uv sync` in `backend/` and `corepack pnpm install` in `web/`.

## 1. A personal Neon branch

Every developer has their own branch of the Neon project, so nobody shares data or breaks anyone's schema.

```sh
neon checkout dev-<name> --create   # branch named dev-<name>, e.g. dev-kasia
neon env pull                       # writes DATABASE_URL for that branch
```

Put the result in `.env.local` at the repo root. It is git-ignored (`.env.*`); never commit it, and never paste its values into issues or chat.

```sh
cp .env.example .env.local          # start from the template, then fill in the pulled values
```

`.env.local` needs at least `DATABASE_URL`. Variables:

| Variable | Needed for | Local value |
| --- | --- | --- |
| `DATABASE_URL` | API | The Neon dev branch URL. The plain `postgresql://` form Neon shows is accepted; the code adds the `+psycopg` driver. |
| `TEST_DATABASE_URL` | Database tests | The same dev branch URL. Tests that need a database are skipped while it is unset. |
| `LOG_FORMAT` | API | `console` for readable logs (default `json`). |
| `MAIL_BACKEND` | API | `console` (default). See "Email". |
| `JWT_SIGNING_KEYS`, `JWT_ACTIVE_KID` | Sign-in | Leave empty: local runs use a built-in dev key. See [auth-keys.md](auth-keys.md). |
| `PUBLIC_WEB_URL` | Links in account emails | `http://localhost:5173` (default, the Vite dev server). |
| `PROXY_SHARED_SECRET` | Rate limits behind the Pages proxy | Leave unset: the socket peer counts. |
| `R2_ENDPOINT`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_BUCKET`, `R2_REGION`, `R2_ADDRESSING_STYLE` | Uploads and streaming (`watify.storage`) | See "Object storage". |
| `API_ORIGIN` | Web dev proxy | `http://localhost:8000` (default). |
| `DATABASE_URL_UNPOOLED` | Worker | Neon's direct URL (`neon env pull` writes it); empty uses `DATABASE_URL`. LISTEN/NOTIFY needs it, else new jobs wait for the 5 s poll. |
| `WORKER_WAKE_URL` | API | `http://localhost:8080` when you run the worker; empty sends no wakes. |
| `WORKER_EXIT_WHEN_IDLE_SECONDS` | Worker | Leave unset so the worker stays on. |
| `GOOGLE_WEB_CLIENT_ID`, `GOOGLE_WEB_CLIENT_SECRET`, `GOOGLE_ANDROID_CLIENT_ID` | Sign in with Google | Leave unset to hide the Google button. See "Google sign-in". |

`.env.example` lists every variable with a placeholder.

### Dev branches expire

`neon.ts` gives new non-default branches a 7-day TTL. When yours is gone (the API cannot connect, `/readyz` returns 503), create it again and refresh the file:

```sh
neon checkout dev-<name> --create
neon env pull
```

Then run the migrations again (once Alembic lands, `uv run alembic upgrade head` in `backend/`). Nothing on a dev branch is worth keeping.

## 2. Run the API

From `backend/`:

```sh
uv run --env-file ../.env.local uvicorn --factory watify.api:create_app
```

On Windows this form (no `--reload`) needs the selector loop, because psycopg's async driver cannot use Windows' default event loop:

```sh
uv run --env-file ../.env.local uvicorn --factory watify.api:create_app --loop asyncio:SelectorEventLoop
```

With `--reload`, uvicorn picks its own loop and the flag is not needed (see `backend/README.md`).

Check it (any shell):

```sh
curl -i http://localhost:8000/healthz   # 200, no database needed
curl -i http://localhost:8000/readyz    # 200 when the Neon branch answers, 503 otherwise
```

`/readyz` returning 200 proves `DATABASE_URL` works end to end. The first request after a pause can take a second or two while the Neon compute wakes up.

## 3. Run the web client

From `web/`, in a second terminal, with the API running:

```sh
corepack pnpm dev    # http://localhost:5173
```

The dev server proxies `/api/*` to `http://localhost:8000` and removes the `/api` prefix, exactly like the Cloudflare Pages Function does in production (D-023). So `http://localhost:5173/api/readyz` reaches the API's `/readyz`, and the browser sees one origin, as in production. To point the web at another API, set `API_ORIGIN` in the shell before `corepack pnpm dev`.

## 4. Run the worker

The worker runs the jobs of the Postgres job queue (Procrastinate, D-015, D-035). In `backend/`:

```sh
uv run --env-file ../.env.local python -m watify.worker    # /wake and /healthz on http://localhost:8080
```

With `WORKER_EXIT_WHEN_IDLE_SECONDS` unset it stays on; on Fly the same variable makes it exit when idle. It needs the database migrated (`uv run --env-file ../.env.local alembic upgrade head`). The tasks that need ffmpeg and the analyzer arrive with #10 and #11 and run only on Linux (D-031); the reindex jobs run anywhere.

## 5. Seed data you can sign in with

The seed (`backend/src/watify/seed.py`) fills the database with five named users, their tracks, likes, follows and a playlist. With a password, those five users can sign in, so you can try the app as an uploader, a listener or an admin without registering. In `backend/`, with the database migrated and the same `--env-file` as the API in section 2:

```sh
SEED_PASSWORD='<choose one>' uv run --env-file <your env file> python -m watify.seed
```

`--password '<choose one>'` works too, but the environment variable keeps the password out of your shell history. It must meet the app's password rules (at least 8 characters, with a lowercase letter, an uppercase letter, a digit and a symbol); a weak one stops the command before it writes anything. In PowerShell, set it first: `$env:SEED_PASSWORD = '<choose one>'`.

Then sign in with that password as:

| Email | Role |
|---|---|
| `admin@example.com` | admin |
| `uploader1@example.com`, `uploader2@example.com` | user with tracks |
| `listener1@example.com`, `listener2@example.com` | user with likes, follows and a playlist |

Their emails are verified and the current terms accepted. Re-running is safe: nothing is duplicated, and a database seeded before (with the old `@seed.watify.test` addresses) gets the new addresses and the password. Without a password the seed leaves logins as they are. Bulk users (`--tracks N`) never get a password. The seed refuses to run against production (`ENVIRONMENT=production`, or `NEON_BRANCH` `main` or `production`).

With Docker Compose (D-056), the same from the repo root:

```sh
docker compose exec -e SEED_PASSWORD='<choose one>' api python -m watify.seed
```

## Email: the console mailer

`MAIL_BACKEND=console` (the default) does not send anything. Each email is written to the API log with its recipient, subject, body and a `links` list, so you open the verification or reset link straight from the terminal. Set `LOG_FORMAT=console` to read it comfortably. The links point at the web app (`PUBLIC_WEB_URL`): `/verify-email?token=...` and `/reset-password?token=...`; until those pages exist, post the token yourself, for example `curl -X POST localhost:8000/auth/verify -H 'content-type: application/json' -d '{"token":"..."}'`.

To send real mail, set `MAIL_BACKEND=smtp` with `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_SECURITY` and `MAIL_FROM` (any SMTP relay; `backend/src/watify/mail.py`).

## Object storage

Local runs use the real R2 bucket `watify-media` through the S3 API only (D-006, D-016), with no local emulator. To keep dev data out of production data:

- Set `R2_ADDRESSING_STYLE=virtual` and `R2_REGION=auto` for R2.
- Planned: `R2_KEY_PREFIX=dev/<name>/` puts every key your runs write under that prefix. `watify.storage` does not read it yet; until it does, use a separate dev bucket or delete what you uploaded.
- Use an R2 API token the owner scoped to this bucket for development (never the production token), kept in `.env.local`.
- Delete your prefix when you are done.

`watify.storage` (#8) reads these variables; the upload and stream endpoints come with #9 and #10. The storage integration tests run against SeaweedFS in CI, and locally only when `TEST_S3_ENDPOINT` points at an S3 endpoint.

To show `/download` without a real release (D-096), `uv run python -m watify.app_release seed <any file>` stores that file as the APK and writes `app/android/latest.json` next to it; `GET /app/android` then answers it within a minute. It refuses R2 and `ENVIRONMENT=production` (a seeded manifest there would be offered to every phone), so run it against the Compose stack's SeaweedFS (D-056), not against the real bucket.

## Google sign-in

Google sign-in (D-010, D-100) is off while `GOOGLE_WEB_CLIENT_ID` and `GOOGLE_WEB_CLIENT_SECRET` are unset: `GET /auth/google` answers `enabled: false` and the clients hide the button. To try it locally, ask the owner for the web client's id and secret (Google Cloud project `watify`, client `watify-web`) and put them in `.env.local` with `GOOGLE_ANDROID_CLIENT_ID`; never in a file git tracks. The web client already allows `http://localhost:5173/api/auth/google/callback`, so keep `PUBLIC_WEB_URL` at its default and open the web through the Vite dev server.

The consent screen is in **Testing** until the closed beta (D-100): only Google accounts the owner listed as test users can sign in. Anyone else gets Google's "access blocked" page.

### A debug build on your own machine

Google matches an Android app by its package and the SHA-1 of the key that signed it, so every developer's debug keystore needs its own Android OAuth client (D-100). The app needs no change: it asks the API for the web client id.

1. Print your debug key's SHA-1: in `android/`, `./gradlew :app:signingReport` (variant `debug`, line `SHA1`). It reads `~/.android/debug.keystore`, the one Android Studio made for you; never share or commit that file.
2. Send the SHA-1 (it is not a secret) and the Google account you test with to the owner.
3. The owner, in Google Cloud project `watify`, Google Auth Platform: Clients, Create client, type Android, name `watify-android-debug-<name>`, package `app.watify`, your SHA-1; then Audience, Test users, add your Google account.
4. Install a debug build and choose "Continue with Google". A Credential Manager error about the developer console usually means the SHA-1 or the package does not match a client yet (new clients can take a few minutes).

The release build is signed with Watify's release key (D-096), which has its own client, so released apps work for every test user.

## Database tests

```sh
cd backend
TEST_DATABASE_URL="<dev branch URL>" uv run pytest
```

Or load the file: `uv run --env-file ../.env.local pytest`. Without `TEST_DATABASE_URL` the database tests are skipped and the rest run. CI always has a Postgres 18 + pgvector service container, so CI covers what you skip.

## Checks before you push

- Backend (in `backend/`): `uv run ruff check . && uv run ruff format --check .`, `uv run pyright`, `uv run pytest`.
- Web (in `web/`): `corepack pnpm lint`, `corepack pnpm typecheck`, `corepack pnpm build`.
- Hooks: `uvx pre-commit run --all-files`.
