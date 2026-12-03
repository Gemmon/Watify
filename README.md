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

Push to any branch and CI checks it; a green push to `main` deploys. See [CI/CD setup](docs/operations/ci-cd.md).

## Before your first commit

```sh
corepack pnpm --dir web install   # the prettier and eslint hooks use web's pinned tools
uvx pre-commit install            # run the hooks on every commit
uvx pre-commit run --all-files    # check the whole tree
```

The ktlint hook needs a JDK on `PATH`. Never commit `.env`, tokens or keys; `.env.example` holds placeholders only.
