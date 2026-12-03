import asyncio
import os
import sys
from collections.abc import Iterator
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
