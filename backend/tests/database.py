"""Helpers for tests that run migrations: Alembic config, scratch databases, the doc.

Database tests run only when TEST_DATABASE_URL points at a Postgres 18 with pgvector
(the CI service container, or a Neon dev branch locally). Each scratch database is
created next to it and dropped afterwards, so the round trip always starts empty.
"""

import io
import os
import re
import uuid
from collections.abc import Generator
from contextlib import contextmanager
from pathlib import Path

import pytest
from alembic.config import Config
from pydantic import SecretStr
from sqlalchemy import create_engine, make_url, text

from watify.settings import Settings

BACKEND = Path(__file__).resolve().parents[1]
DATA_MODEL_DOC = BACKEND.parent / "docs" / "architecture" / "data-model.md"

needs_database = pytest.mark.skipif(
    "TEST_DATABASE_URL" not in os.environ, reason="needs TEST_DATABASE_URL (Postgres + pgvector)"
)

# The doc writes `timestamptz`; PostgreSQL's format_type() spells it out.
_TYPE_ALIASES = {"timestamptz": "timestamp with time zone"}


def alembic_config(database_url: str, output_buffer: io.StringIO | None = None) -> Config:
    config = Config(str(BACKEND / "alembic.ini"), output_buffer=output_buffer)
    config.attributes["database_url"] = database_url
    config.attributes["configure_logging"] = False
    return config


def server_url() -> str:
    """TEST_DATABASE_URL with the psycopg driver, as the app would read it."""
    url = SecretStr(os.environ["TEST_DATABASE_URL"])
    return Settings(database_url=url).database_url.get_secret_value()


@contextmanager
def scratch_database() -> Generator[str]:
    """Create an empty database next to TEST_DATABASE_URL; yield its URL; drop it."""
    base = make_url(server_url())
    name = f"watify_test_{uuid.uuid4().hex[:12]}"
    admin = create_engine(base, isolation_level="AUTOCOMMIT")
    try:
        with admin.connect() as connection:
            connection.execute(text(f'CREATE DATABASE "{name}"'))
        try:
            yield base.set(database=name).render_as_string(hide_password=False)
        finally:
            with admin.connect() as connection:
                connection.execute(text(f'DROP DATABASE IF EXISTS "{name}" WITH (FORCE)'))
    finally:
        admin.dispose()


type Columns = dict[str, tuple[str, bool]]


def documented_schema() -> dict[str, Columns]:
    """Tables in data-model.md: `### name` headings, each followed by one column table.

    Returns {table: {column: (type, nullable)}} from the Column, Type and Null cells.
    """
    schema: dict[str, Columns] = {}
    table: str | None = None
    for line in DATA_MODEL_DOC.read_text(encoding="utf-8").splitlines():
        if line.startswith("## "):
            table = None
        elif heading := re.fullmatch(r"### `?([a-z_0-9]+)`?", line.strip()):
            table = str(heading.group(1))
            schema[table] = {}
        elif table is not None and line.startswith("|"):
            cells = [cell.strip().strip("*`") for cell in line.strip().strip("|").split("|")]
            if cells[0] in ("Column", "") or set(cells[0]) <= {"-", ":"}:
                continue
            column_type = cells[1].strip("`")
            schema[table][cells[0]] = (
                _TYPE_ALIASES.get(column_type, column_type),
                cells[2] == "yes",
            )
    return schema
