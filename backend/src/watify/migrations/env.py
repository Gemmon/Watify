"""Alembic environment: runs the migrations in `versions/` against DATABASE_URL.

The URL comes from the environment through `Settings` (D-006); tests and tools may
pass another one in `config.attributes["database_url"]`. Migrations run on a plain
synchronous psycopg connection, one transaction for the whole run.
"""

from logging.config import fileConfig

from alembic import context
from alembic.operations.ops import MigrationScript
from alembic.runtime.migration import MigrationContext
from sqlalchemy import create_engine, pool

from watify.db import metadata
from watify.settings import Settings

config = context.config

if config.config_file_name is not None and config.attributes.get("configure_logging", True):
    fileConfig(config.config_file_name, disable_existing_loggers=False)


def database_url() -> str:
    url = config.attributes.get("database_url")
    if isinstance(url, str):
        return url
    return Settings().database_url.get_secret_value()


def refuse_empty_autogenerate(
    context: MigrationContext, revision: object, directives: list[MigrationScript]
) -> None:
    """Autogenerate against an empty metadata would drop every table: refuse it.

    The schema is written by hand in `versions/` until ORM models describe all of it.
    """
    del context, revision
    if getattr(config.cmd_opts, "autogenerate", False) and not metadata.tables:
        directives.clear()
        raise SystemExit(
            "autogenerate is off: watify.db.metadata has no tables yet, so it would drop "
            "the whole schema. Write the migration by hand."
        )


def run_migrations_offline() -> None:
    context.configure(
        url=database_url(),
        target_metadata=metadata,
        literal_binds=True,
        dialect_opts={"paramstyle": "named"},
    )
    with context.begin_transaction():
        context.run_migrations()


def run_migrations_online() -> None:
    engine = create_engine(database_url(), poolclass=pool.NullPool)
    with engine.connect() as connection:
        context.configure(
            connection=connection,
            target_metadata=metadata,
            process_revision_directives=refuse_empty_autogenerate,
        )
        with context.begin_transaction():
            context.run_migrations()
    engine.dispose()


if context.is_offline_mode():
    run_migrations_offline()
else:
    run_migrations_online()
