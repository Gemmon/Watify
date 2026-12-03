"""The Alembic baseline, rendered offline as SQL, matches docs/architecture/data-model.md (#6)."""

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


def test_upgrade_creates_exactly_the_documented_tables() -> None:
    created = set(re.findall(r"CREATE TABLE (\w+)", offline_sql("upgrade"))) - {"alembic_version"}

    assert created == set(documented_schema())


def test_downgrade_drops_every_table_it_created() -> None:
    dropped = set(re.findall(r"DROP TABLE (\w+)", offline_sql("downgrade"))) - {"alembic_version"}

    assert dropped == set(documented_schema())
