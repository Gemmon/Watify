"""Write the API contract to backend/openapi.json (plan.md § 2).

    uv run python -m watify.export_openapi            # write backend/openapi.json
    uv run python -m watify.export_openapi --check    # exit 1 if the file is stale (CI)
    uv run python -m watify.export_openapi -o out.json

The output is stable: keys sorted, two-space indent, LF line ends, final newline, so
an unchanged API gives a byte-identical file. The web and Android clients are
generated from it; never hand-edit them.
"""

import argparse
import json
import sys
from pathlib import Path
from typing import Any

from watify.api import create_app
from watify.settings import Settings

DEFAULT_OUTPUT = Path(__file__).resolve().parents[2] / "openapi.json"


def render_openapi() -> str:
    # Fixed settings: the contract must not depend on the environment it is exported in.
    app = create_app(Settings(environment="test", release_sha="openapi", log_level="WARNING"))
    schema: dict[str, Any] = app.openapi()
    return json.dumps(schema, indent=2, sort_keys=True, ensure_ascii=False) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="python -m watify.export_openapi",
        description="Write the API contract to backend/openapi.json.",
    )
    parser.add_argument("-o", "--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument(
        "--check", action="store_true", help="fail if the file differs instead of writing"
    )
    args = parser.parse_args(argv)
    output: Path = args.output
    rendered = render_openapi()

    if args.check:
        current = output.read_text(encoding="utf-8") if output.exists() else None
        if current != rendered:
            print(
                f"{output} is stale: run `uv run python -m watify.export_openapi`", file=sys.stderr
            )
            return 1
        print(f"{output} is up to date")
        return 0

    output.write_text(rendered, encoding="utf-8", newline="\n")
    print(f"wrote {output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
