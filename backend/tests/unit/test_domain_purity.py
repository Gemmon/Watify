"""watify.domain stays pure Python, so its unit tests need no services (#40)."""

import ast
import importlib
from pathlib import Path

FORBIDDEN = {"fastapi", "sqlalchemy", "psycopg", "boto3", "starlette", "alembic"}


def test_domain_imports_no_framework() -> None:
    package = importlib.import_module("watify.domain")
    assert package.__file__ is not None
    for path in Path(package.__file__).parent.rglob("*.py"):
        for node in ast.walk(ast.parse(path.read_text(encoding="utf-8"))):
            if isinstance(node, ast.Import):
                names = [alias.name for alias in node.names]
            elif isinstance(node, ast.ImportFrom) and node.module:
                names = [node.module]
            else:
                continue
            assert not FORBIDDEN & {name.split(".")[0] for name in names}, path
