import asyncio
import os
import sys
import uuid
from collections.abc import Generator, Iterator
from typing import Any
from uuid import UUID

import pytest
from alembic import command
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, create_engine, text

from tests.database import alembic_config, scratch_database
from watify.accounts.tokens import AccessTokenSigner
from watify.api import create_app
from watify.settings import Settings

# psycopg's async driver cannot run on Windows' default Proactor event loop.
BACKEND_OPTIONS: dict[str, Any] = (
    {"loop_factory": asyncio.SelectorEventLoop} if sys.platform == "win32" else {}
)

# Port 9 (discard) on localhost: nothing listens, so connections fail fast.
UNREACHABLE_DB = "postgresql+psycopg://watify:watify@127.0.0.1:9/watify"


def make_settings(**overrides: Any) -> Settings:
    values: dict[str, Any] = {
        "environment": "test",
        "release_sha": "abc1234",
        "database_url": UNREACHABLE_DB,
        "readiness_timeout_seconds": 2.0,
    }
    values.update(overrides)
    return Settings(**values)


def make_client(app: FastAPI, **kwargs: Any) -> TestClient:
    return TestClient(app, backend_options=BACKEND_OPTIONS, **kwargs)


TEST_BUCKET = "watify-test"


def s3_settings() -> dict[str, Any]:
    """Settings for the test S3 endpoint (SeaweedFS in CI); pass to `make_settings`."""
    endpoint = os.environ.get("TEST_S3_ENDPOINT")
    if not endpoint:
        pytest.skip("needs TEST_S3_ENDPOINT (an S3 API such as SeaweedFS)")
    return {
        "r2_endpoint": endpoint,
        "r2_access_key_id": os.environ.get("TEST_S3_ACCESS_KEY", "local-access-key"),
        "r2_secret_access_key": os.environ.get("TEST_S3_SECRET_KEY", "local-secret-key"),
        "r2_bucket": TEST_BUCKET,
        "r2_region": "us-east-1",
        "r2_addressing_style": "path",
    }


def create_user(engine: Engine, *, accept_terms: bool = True) -> UUID:
    """An active, verified user; with `accept_terms`, of the current terms version."""
    # Imported here: importing watify.accounts.service before watify.api is circular.
    from watify.accounts.service import CURRENT_TERMS_SQL

    with engine.begin() as connection:
        user_id: UUID = connection.execute(
            text(
                "INSERT INTO users (email, display_name, email_verified_at) "
                "VALUES (:email, 'Test user', now()) RETURNING id"
            ),
            {"email": f"user-{uuid.uuid4().hex[:12]}@example.com"},
        ).scalar_one()
        if accept_terms:
            connection.execute(
                text(
                    "INSERT INTO terms_acceptances (user_id, terms_version) "
                    f"VALUES (:id, ({CURRENT_TERMS_SQL}))"
                ),
                {"id": user_id},
            )
    return user_id


def set_row(db: Engine, sql: str, **params: object) -> None:
    """Run one write statement on its own transaction (arranging rows for a test)."""
    with db.begin() as connection:
        connection.execute(text(sql), params)


def make_admin(db: Engine) -> UUID:
    """An active user with the admin role (the CLI is the only other way to get one)."""
    admin = create_user(db)
    set_row(db, "UPDATE users SET role = 'admin' WHERE id = :id", id=admin)
    return admin


def block(db: Engine, blocker: UUID, blocked: UUID) -> None:
    set_row(
        db,
        "INSERT INTO blocks (blocker_id, blocked_id) VALUES (:a, :b) ON CONFLICT DO NOTHING",
        a=blocker,
        b=blocked,
    )


def unblock(db: Engine, blocker: UUID, blocked: UUID) -> None:
    set_row(
        db, "DELETE FROM blocks WHERE blocker_id = :a AND blocked_id = :b", a=blocker, b=blocked
    )


def make_track(
    db: Engine, owner: UUID, *, status: str = "published", visibility: str = "public"
) -> UUID:
    """A track row in any state, without files (title `A track`, `published_at` now)."""
    with db.begin() as connection:
        return connection.execute(
            text(
                "INSERT INTO tracks (owner_id, title, status, visibility, published_at) "
                "VALUES (:owner, 'A track', :status, :visibility, now()) RETURNING id"
            ),
            {"owner": owner, "status": status, "visibility": visibility},
        ).scalar_one()


def make_comment(db: Engine, track: UUID, author: UUID) -> UUID:
    """A comment row (the comments API is tested in test_comments)."""
    with db.begin() as connection:
        return connection.execute(
            text(
                "INSERT INTO comments (track_id, author_id, body) VALUES (:t, :a, 'Nice') "
                "RETURNING id"
            ),
            {"t": track, "a": author},
        ).scalar_one()


def make_playlist(db: Engine, owner: UUID, *, visibility: str = "public") -> UUID:
    """A playlist row (there is no playlists API before #19)."""
    with db.begin() as connection:
        return connection.execute(
            text(
                "INSERT INTO playlists (owner_id, title, visibility) "
                "VALUES (:owner, 'Mix', :visibility) RETURNING id"
            ),
            {"owner": owner, "visibility": visibility},
        ).scalar_one()


def bearer(app: FastAPI, user_id: UUID) -> dict[str, str]:
    """An Authorization header for `user_id`, signed by the app's own signer."""
    signer: AccessTokenSigner = app.state.access_tokens
    return {"Authorization": f"Bearer {signer.issue(user_id)}"}


# CI sets this, so a skipped integration test is a failure there, never a quiet pass (#40).
REQUIRE_INTEGRATION = os.environ.get("WATIFY_REQUIRE_INTEGRATION") == "1"
REQUIRED_SERVICES = ("TEST_DATABASE_URL", "TEST_S3_ENDPOINT")


def pytest_collection_modifyitems(items: list[pytest.Item]) -> None:
    """Mark everything under tests/integration; in CI the services must be configured."""
    integration = [item for item in items if "integration" in item.path.parts]
    for item in integration:
        item.add_marker(pytest.mark.integration)
    missing = [name for name in REQUIRED_SERVICES if name not in os.environ]
    if REQUIRE_INTEGRATION and integration and missing:
        raise pytest.UsageError(f"WATIFY_REQUIRE_INTEGRATION=1 but {', '.join(missing)} is not set")


@pytest.hookimpl(wrapper=True)
def pytest_runtest_makereport(
    item: pytest.Item, call: pytest.CallInfo[None]
) -> Generator[None, pytest.TestReport, pytest.TestReport]:
    """With WATIFY_REQUIRE_INTEGRATION=1, an integration test that skips fails instead."""
    report = yield
    if REQUIRE_INTEGRATION and report.skipped and item.get_closest_marker("integration"):
        report.outcome = "failed"
        report.longrepr = f"integration test skipped in CI: {report.longrepr}"
    return report


@pytest.fixture(scope="session")
def migrated_database_url() -> Iterator[str]:
    """A scratch database at `alembic upgrade head`, shared by the session's tests."""
    if "TEST_DATABASE_URL" not in os.environ:
        pytest.skip("needs TEST_DATABASE_URL (Postgres + pgvector)")
    with scratch_database() as url:
        command.upgrade(alembic_config(url), "head")
        yield url


@pytest.fixture
def db(migrated_database_url: str) -> Iterator[Engine]:
    """A synchronous engine on the migrated test database, for arranging and checking rows."""
    engine = create_engine(migrated_database_url)
    yield engine
    engine.dispose()


@pytest.fixture
def settings() -> Settings:
    return make_settings()


@pytest.fixture
def app(settings: Settings) -> FastAPI:
    return create_app(settings)


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app, raise_server_exceptions=False) as test_client:
        yield test_client
