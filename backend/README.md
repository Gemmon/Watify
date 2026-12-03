# backend

The Watify API (FastAPI) and the audio analysis worker. They are one Python project, package `watify`, built into two images (D-012, D-013).

| File | What it is |
|---|---|
| `src/watify/` | the package |
| `tests/` | pytest tests |
| `Dockerfile.api` | API image (uvicorn) |
| `Dockerfile.worker` | worker image (queue consumer, ffmpeg, analyzer) |
| `openapi.json` | the exported API contract, from #4 on; never hand-edit the clients generated from it |

## Native commands

Python 3.14 and [uv](https://docs.astral.sh/uv/). uv installs the pinned Python by itself.

```sh
uv sync                 # create .venv with dev tools
uv run pytest           # tests
uv run ruff check .     # lint
uv run ruff format .    # format
uv run pyright          # types (strict)
```

The project-wide commands run through Docker; see the root [README](../README.md).
