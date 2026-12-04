"""The migrations, rendered offline as SQL, match docs/architecture/data-model.md (#6, #5)."""

import io
import re

from alembic import command

from tests.database import alembic_config, documented_schema

OFFLINE_URL = "postgresql+psycopg://offline@localhost/watify"


def offline_sql(action: str) -> str:
    buffer = io.StringIO()
    config = alembic_config(OFFLINE_URL, output_buffer=buffer)
    if action == "upgrade":
        command.upgrade(config, "head", sql=True)
    else:
        command.downgrade(config, "head:base", sql=True)
    return buffer.getvalue()


def test_the_doc_lists_tables_with_columns() -> None:
    schema = documented_schema()

    assert len(schema) >= 20
    assert all(schema.values()), [table for table, columns in schema.items() if not columns]


def replay_tables(sql: str, tables: set[str]) -> set[str]:
    """The tables left after running the CREATE and DROP TABLE statements of `sql` in order."""
    tables = set(tables)
    for action, table in re.findall(r"(CREATE|DROP) TABLE (\w+)", sql):
        if action == "CREATE":
            tables.add(table)
        else:
            tables.discard(table)
    return tables - {"alembic_version"}


def test_upgrade_creates_exactly_the_documented_tables() -> None:
    assert replay_tables(offline_sql("upgrade"), set()) == set(documented_schema())


def test_downgrade_drops_every_table_it_created() -> None:
    assert replay_tables(offline_sql("downgrade"), set(documented_schema())) == set()
