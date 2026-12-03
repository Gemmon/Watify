# backend

The Watify API (FastAPI) and the audio analysis worker. They are one Python project, package `watify`, built into two images (D-012, D-013).

| Path | What it is |
|---|---|
| `src/watify/api/` | the HTTP API: `create_app()` factory, request middleware, problem+json errors, pagination, one router per domain in `routers/` |
| `src/watify/settings.py` | configuration, read only from environment variables (names in the root `.env.example`) |
| `src/watify/logs.py` | structlog JSON logging |
| `src/watify/db.py` | SQLAlchemy 2 async engine (psycopg 3) and the per-request session |
| `src/watify/export_openapi.py` | writes `openapi.json` |
| `tests/` | pytest tests |
| `Dockerfile.api` | API image (uvicorn) |
| `Dockerfile.worker` | worker image (queue consumer, ffmpeg, analyzer) |
| `openapi.json` | the exported API contract; the web and Android clients are generated from it, never hand-edited |

## Native commands

Python 3.14 and [uv](https://docs.astral.sh/uv/). uv installs the pinned Python by itself.

```sh
uv sync                                   # create .venv with dev tools
uv run pytest                             # tests
uv run ruff check . && uv run ruff format --check .
uv run pyright                            # types (strict)
uv run python -m watify.export_openapi    # rewrite openapi.json after any API change
uv run python -m watify.export_openapi --check   # fails if openapi.json is stale
```

Run the API locally (needs a Postgres for `/readyz`; `/healthz` works without one):

```sh
uv run uvicorn --factory watify.api:create_app --reload
```

On Windows without `--reload`, add `--loop asyncio:SelectorEventLoop`: psycopg's async driver cannot use Windows' default event loop. Set `LOG_FORMAT=console` for readable logs.

Tests that need a real database run only when `TEST_DATABASE_URL` is set.

The project-wide commands run through Docker; see the root [README](../README.md).

## API conventions

- **Errors** are RFC 9457 `application/problem+json` with `type`, `title`, `status`, `detail`, `instance` and a `request_id`; validation errors (422) add `errors`. Raise `ProblemError(status, detail, ...)` from any handler. The `Problem` schema is in `openapi.json`; document error responses with `responses=problem_responses(...)`.
- **Every response** carries `X-Request-ID` (an incoming safe one is reused) and `X-Release` (`RELEASE_SHA`). Every log line of a request carries the same `request_id`; query strings are never logged.
- **Lists that can grow** use keyset pagination: `PageParams` dependency, `keyset_after(...)`, `build_page(...)` returning `Page[T]` with `items` and `next_cursor`.
- **Health:** `/healthz` touches nothing; `/readyz` runs `SELECT 1` within `READINESS_TIMEOUT_SECONDS` and answers 503 otherwise.
