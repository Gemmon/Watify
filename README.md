# Watify

Watify is an app for sharing and listening to music: upload tracks, stream them on the web and on Android, find music by genre, BPM and text, and get recommendations from your taste and listening history. It is a non-commercial MVP built by a small team and its AI coding agents, sized for under 1,000 users.

- Plan: [plan.md](plan.md)
- Documentation, requirements and architecture: [docs/README.md](docs/README.md)
- Decisions and their reasons: [docs/decisions-log.md](docs/decisions-log.md)
- How work is planned, split and closed: [AGENTS.md](AGENTS.md)

## Layout

| Folder | What it holds |
|---|---|
| [`backend/`](backend/README.md) | FastAPI API and audio analysis worker (Python 3.14, uv) |
| [`web/`](web/README.md) | React + Vite single-page app (TypeScript, pnpm) |
| [`android/`](android/README.md) | Android app (Kotlin, Jetpack Compose, Gradle) |
| [`infra/`](infra/README.md) | Deployment files: Fly.io, Cloudflare, VPS |
| `docs/` | Requirements, architecture, ADRs, plans |
| `.github/workflows/` | CI and deployment |

## Prerequisites

No Docker needed (D-031): GitHub Actions runs the database-backed tests and image builds, and deploys `main`.

- [uv](https://docs.astral.sh/uv/) for the backend (it installs Python 3.14 itself)
- Node.js 22+ with corepack for the web (pnpm is pinned in `web/package.json`)
- JDK 21 and Android Studio, only for Android work

## Quickstart

```sh
cd backend && uv sync && uv run pytest && cd ..
corepack pnpm --dir web install && corepack pnpm --dir web dev
```

### With Docker (optional)

If you have Docker and want the whole stack without installing Postgres, SeaweedFS or the analyzer models (D-056), run this from the repo root. Native commands above stay the default and nothing here is required.

```sh
docker compose up --build --wait   # Postgres 18 + pgvector, SeaweedFS, API, worker, web
```

The first build is slow (the worker image holds Essentia and its models). Then open http://localhost:5173 (web) or http://localhost:8000/docs (API). Account emails go to the API log: `docker compose logs api`.

| To | Run |
|---|---|
| Seed test data | `docker compose exec api python -m watify.seed`; add `-e SEED_PASSWORD='<choose one>'` after `exec` to sign in as `admin@example.com`, `uploader1@example.com` and the others ([local dev](docs/operations/local-dev.md#5-seed-data-you-can-sign-in-with)) |
| Run the backend tests against the stack | `docker compose run --rm tests` (extra arguments go to pytest; the first run installs the analysis group and fetches the analyzer models, so nothing skips; `TESTS_LIGHT=1` for a quick run without them) |
| Restart the worker after a code change | `docker compose restart worker` (the API and web reload on their own) |
| Stop, keeping data / dropping it | `docker compose down` / `docker compose down -v` |

Config is in `.env.compose` (placeholders only). To run next to a native setup, move the ports: `API_PORT`, `WEB_PORT`, `POSTGRES_PORT`, `S3_PORT` (shell variables or a git-ignored `.env`). `compose.yaml` is the shared base and `compose.override.yaml` the development parts, which Compose reads on its own.

Push to any branch and CI checks it; a green push to `main` deploys. See [CI/CD setup](docs/operations/ci-cd.md).

## Before your first commit

```sh
corepack pnpm --dir web install   # the prettier and eslint hooks use web's pinned tools
uvx pre-commit install            # run the hooks on every commit
uvx pre-commit run --all-files    # check the whole tree
```

The ktlint hook needs a JDK on `PATH`. Never commit `.env`, tokens or keys; `.env.example` holds placeholders only.

## License

The whole repository is licensed under the [GNU Affero General Public License, version 3 or later](LICENSE) (AGPL-3.0-or-later). Watify stays non-commercial (D-103).

It uses these third-party components; details and links are in [docs/third-party-licenses.md](docs/third-party-licenses.md), which the web and Android apps also show:

- Essentia (AGPL-3.0), by MTG-UPF, for audio analysis.
- The Essentia Discogs-EffNet, Genre Discogs400 and TempoCNN model weights (CC BY-NC-SA 4.0): non-commercial use only, which is why Watify cannot earn money without a new decision.
- FFmpeg from Debian (GPL-2.0-or-later), run as a separate program.
