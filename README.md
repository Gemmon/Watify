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

- [Docker Desktop](https://www.docker.com/products/docker-desktop/) (or Docker Engine with Compose v2): every project command runs through it.
- For native work on one component: [uv](https://docs.astral.sh/uv/) (backend), Node.js 22+ with corepack (web; pnpm is pinned in `web/package.json`), JDK 21 and Android Studio (android).

## Quickstart

```sh
cp .env.example .env
docker compose up --build --wait
```

The compose stack arrives with issue #2; until then, use each component's native commands from its README.

## Before your first commit

```sh
corepack pnpm --dir web install   # the prettier and eslint hooks use web's pinned tools
uvx pre-commit install            # run the hooks on every commit
uvx pre-commit run --all-files    # check the whole tree
```

The ktlint hook needs a JDK on `PATH`. Never commit `.env`, tokens or keys; `.env.example` holds placeholders only.
