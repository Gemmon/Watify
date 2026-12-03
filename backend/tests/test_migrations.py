"""The Alembic baseline matches docs/architecture/data-model.md and round-trips (#6)."""

import io
import re
import uuid

from alembic import command
from sqlalchemy import Connection, create_engine, text

from tests.database import (
    alembic_config,
    documented_schema,
    needs_database,
    scratch_database,
)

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


SCHEMA_QUERY = text(
    """
    SELECT c.relname, a.attname, format_type(a.atttypid, a.atttypmod), NOT a.attnotnull
    FROM pg_attribute AS a
    JOIN pg_class AS c ON c.oid = a.attrelid
    JOIN pg_namespace AS n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p')
      AND a.attnum > 0 AND NOT a.attisdropped AND c.relname <> 'alembic_version'
    """
)

LEFTOVERS_QUERY = text(
    """
    SELECT 'table ' || relname FROM pg_class
    WHERE relnamespace = 'public'::regnamespace AND relkind IN ('r', 'p', 'i', 'S', 'v')
      AND relname NOT IN ('alembic_version', 'alembic_version_pkc')
    UNION ALL
    SELECT 'function ' || proname FROM pg_proc WHERE pronamespace = 'public'::regnamespace
    UNION ALL
    SELECT 'extension ' || extname FROM pg_extension WHERE extname <> 'plpgsql'
    UNION ALL
    SELECT 'type ' || typname FROM pg_type
    WHERE typnamespace = 'public'::regnamespace AND typname <> 'alembic_version'
      AND typname <> '_alembic_version'
    """
)


def live_schema(connection: Connection) -> dict[str, dict[str, tuple[str, bool]]]:
    schema: dict[str, dict[str, tuple[str, bool]]] = {}
    for table, column, column_type, nullable in connection.execute(SCHEMA_QUERY):
        schema.setdefault(str(table), {})[str(column)] = (str(column_type), bool(nullable))
    return schema


@needs_database
def test_upgrade_downgrade_upgrade_matches_the_doc() -> None:
    with scratch_database() as url:
        config = alembic_config(url)
        engine = create_engine(url)
        try:
            command.upgrade(config, "head")
            with engine.connect() as connection:
                assert live_schema(connection) == documented_schema()

            command.downgrade(config, "base")
            with engine.connect() as connection:
                assert list(connection.execute(LEFTOVERS_QUERY).scalars()) == []

            command.upgrade(config, "head")
            with engine.connect() as connection:
                assert live_schema(connection) == documented_schema()
        finally:
            engine.dispose()


@needs_database
def test_deleting_an_account_keeps_only_anonymised_rows(migrated_database_url: str) -> None:
    engine = create_engine(migrated_database_url)
    try:
        with engine.begin() as connection:
            uploader, listener = (
                connection.execute(
                    text(
                        "INSERT INTO users (email, display_name) VALUES (:email, :name) "
                        "RETURNING id"
                    ),
                    {"email": f"{name}-{uuid.uuid4().hex}@example.test", "name": name},
                ).scalar_one()
                for name in ("uploader", "listener")
            )
            track = connection.execute(
                text("INSERT INTO tracks (owner_id, title) VALUES (:owner, 'Song') RETURNING id"),
                {"owner": uploader},
            ).scalar_one()
            seed_listener_rows(connection, listener, uploader, track)

            connection.execute(text("DELETE FROM users WHERE id = :id"), {"id": listener})

            counts = connection.execute(
                text(
                    """
                    SELECT
                      (SELECT count(*) FROM listen_events
                         WHERE track_id = :track AND user_id IS NULL),
                      (SELECT count(*) FROM listen_daily
                         WHERE track_id = :track AND user_id IS NULL),
                      (SELECT count(*) FROM reports
                         WHERE target_id = :track AND reporter_id IS NULL),
                      (SELECT count(*) FROM likes WHERE track_id = :track),
                      (SELECT count(*) FROM comments WHERE track_id = :track),
                      (SELECT count(*) FROM follows WHERE followee_id = :uploader),
                      (SELECT count(*) FROM playlists WHERE removed_by IS NULL
                         AND owner_id = :uploader)
                    """
                ),
                {"track": track, "uploader": uploader},
            ).one()
            assert tuple(counts) == (2, 1, 1, 0, 0, 0, 1)

            connection.execute(text("DELETE FROM users WHERE id = :id"), {"id": uploader})
            remaining = connection.execute(
                text("SELECT count(*) FROM listen_events WHERE track_id = :track"),
                {"track": track},
            ).scalar_one()
            assert remaining == 0
    finally:
        engine.dispose()


def seed_listener_rows(
    connection: Connection, listener: uuid.UUID, uploader: uuid.UUID, track: uuid.UUID
) -> None:
    """Everything a listener can leave behind on someone else's track."""
    ids = {"listener": listener, "uploader": uploader, "track": track}
    for statement in (
        "INSERT INTO likes (user_id, track_id) VALUES (:listener, :track)",
        "INSERT INTO follows (follower_id, followee_id) VALUES (:listener, :uploader)",
        "INSERT INTO comments (track_id, author_id, body) VALUES (:track, :listener, 'Nice')",
        "INSERT INTO listen_events (user_id, track_id, event, position_ms, source,"
        " client_event_id, occurred_at)"
        " VALUES (:listener, :track, 'start', 0, 'track', uuidv7(), now()),"
        " (:listener, :track, 'end', 0, 'track', uuidv7(), now())",
        "INSERT INTO listen_daily (day, user_id, track_id, plays)"
        " VALUES (current_date, :listener, :track, 1)",
        "INSERT INTO reports (reporter_id, target_type, target_id, reason)"
        " VALUES (:listener, 'track', :track, 'spam')",
        "INSERT INTO auth_identities (user_id, provider, subject)"
        " VALUES (:listener, 'google', CAST(uuidv7() AS text))",
        "INSERT INTO refresh_tokens (user_id, token_hash, family_id, expires_at)"
        " VALUES (:listener, uuid_send(uuidv7()), uuidv7(), now() + interval '30 days')",
        "INSERT INTO playlists (owner_id, title, removed_at, removed_by)"
        " VALUES (:uploader, 'Mix', now(), :listener)",
        "INSERT INTO audit_log (actor_id, action) VALUES (:listener, 'test')",
    ):
        params = {name: value for name, value in ids.items() if f":{name}" in statement}
        connection.execute(text(statement), params)
