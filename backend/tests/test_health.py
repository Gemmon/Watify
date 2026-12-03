import os

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from tests.conftest import make_client, make_settings
from watify.api import create_app
from watify.api.routers.health import check_database


def test_healthz_is_ok_without_a_database(client: TestClient) -> None:
    # The test settings point at a closed port: liveness must not depend on the database.
    response = client.get("/healthz")

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "release": "abc1234"}


def test_every_response_names_its_release_and_request_id(client: TestClient) -> None:
    response = client.get("/healthz")

    assert response.headers["X-Release"] == "abc1234"
    assert len(response.headers["X-Request-ID"]) == 32


def test_incoming_request_id_is_reused_when_safe(client: TestClient) -> None:
    response = client.get("/healthz", headers={"X-Request-ID": "edge-42.a_b"})

    assert response.headers["X-Request-ID"] == "edge-42.a_b"


@pytest.mark.parametrize("bad", ["has space", "x" * 129, "semi;colon", ""])
def test_unsafe_request_id_is_replaced(client: TestClient, bad: str) -> None:
    response = client.get("/healthz", headers={"X-Request-ID": bad})

    assert response.headers["X-Request-ID"] != bad
    assert len(response.headers["X-Request-ID"]) == 32


def test_readyz_is_ok_when_the_database_answers(app: FastAPI) -> None:
    async def database_ok() -> None:
        return None

    app.dependency_overrides[check_database] = database_ok
    with make_client(app) as client:
        response = client.get("/readyz")

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "release": "abc1234"}


def test_readyz_is_503_problem_when_the_database_is_unreachable(client: TestClient) -> None:
    response = client.get("/readyz")

    assert response.status_code == 503
    assert response.headers["content-type"] == "application/problem+json"
    body = response.json()
    assert body["status"] == 503
    assert body["title"] == "Service Unavailable"
    assert body["detail"] == "The database is not reachable."
    assert body["instance"] == "/readyz"
    assert body["request_id"] == response.headers["X-Request-ID"]
    assert "127.0.0.1" not in response.text  # no connection details leak


@pytest.mark.skipif("TEST_DATABASE_URL" not in os.environ, reason="needs a real Postgres")
def test_readyz_against_a_real_database() -> None:
    app = create_app(make_settings(database_url=os.environ["TEST_DATABASE_URL"]))
    with make_client(app) as client:
        response = client.get("/readyz")

    assert response.status_code == 200
