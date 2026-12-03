import asyncio
import os
import sys
from collections.abc import Generator, Iterator
from typing import Any

import pytest
from alembic import command
from fastapi import FastAPI
from fastapi.testclient import TestClient

from tests.database import alembic_config, scratch_database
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
def settings() -> Settings:
    return make_settings()


@pytest.fixture
def app(settings: Settings) -> FastAPI:
    return create_app(settings)


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app, raise_server_exceptions=False) as test_client:
        yield test_client
