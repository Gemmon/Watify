# D-013. Python toolchain and libraries

- Status: accepted
- Date: 2026-11-22
- Decided by: main agent recommendation from research; accepted by user 2026-11-22 at split review
- Log: [decisions log](../decisions-log.md)

## Context

API and worker share one Python project. essentia-tensorflow's latest wheels are CPython 3.14 (Linux x86_64); librosa 1.0.1 needs Python 3.12+.

## Decision

Python 3.14 (fall back to the newest version essentia-tensorflow ships wheels for, verified in the spike), uv for dependencies and lockfile, ruff (lint + format), pyright (types), pytest; SQLAlchemy 2 (async) + psycopg 3 + Alembic; pydantic v2 + pydantic-settings (env-only config); structlog JSON logs; argon2-cffi via pwdlib for passwords; PyJWT; Authlib and google-auth for Google sign-in; boto3 for S3.

## Reason

Mainstream, maintained, permissively licensed libraries that work the same locally, in Docker and in CI; one lockfile for both images.

## Alternatives considered

- Poetry or pip-tools instead of uv
- mypy instead of pyright
- Tortoise or SQLModel instead of SQLAlchemy

## Consequences

- The worker image is x86_64 only while essentia-tensorflow has no Linux arm64 wheel.

## Sources

- [results/audio-ml-researcher.md](../../results/audio-ml-researcher.md)
- [results/stack-researcher.md](../../results/stack-researcher.md)
