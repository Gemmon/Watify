"""Legal texts and terms re-acceptance against a real database (#27, #28, D-029, D-038)."""

import uuid
from collections.abc import Iterator
from typing import Annotated

import pytest
from fastapi import Depends, FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, create_engine, text

from tests.conftest import make_client, make_settings
from tests.database import needs_database
from tests.integration.test_auth import login, new_email, register_verified
from watify import legal
from watify.accounts.deps import CurrentUser, require_current_terms
from watify.api import create_app

pytestmark = needs_database

DRAFT_VERSION = "2026-12-04-draft"
APPROVED_VERSION = "2026-12-19"
PROXY_SECRET = "proxy-secret-for-tests-" + "x" * 20


@pytest.fixture
def db(migrated_database_url: str) -> Iterator[Engine]:
    engine = create_engine(migrated_database_url)
    yield engine
    engine.dispose()


@pytest.fixture
def client(migrated_database_url: str) -> Iterator[TestClient]:
    app: FastAPI = create_app(
        make_settings(
            database_url=migrated_database_url,
            public_web_url="https://watify.test",
            proxy_shared_secret=PROXY_SECRET,
        )
    )

    @app.post("/test/post", status_code=204)
    async def post_something(
        user: Annotated[CurrentUser, Depends(require_current_terms)],
    ) -> None:
        del user

    with make_client(app, base_url="https://testserver") as test_client:
        yield test_client


def publish(db: Engine, version: str) -> None:
    with db.begin() as connection:
        connection.execute(
            text("INSERT INTO terms_versions (version, published_at) VALUES (:v, now())"),
            {"v": version},
        )


def unpublish(db: Engine, version: str) -> None:
    with db.begin() as connection:
        connection.execute(
            text("DELETE FROM terms_acceptances WHERE terms_version = :v"), {"v": version}
        )
        connection.execute(text("DELETE FROM terms_versions WHERE version = :v"), {"v": version})


def test_the_migrations_publish_the_approved_texts_as_the_current_version(
    client: TestClient,
) -> None:
    assert client.get("/auth/terms").json()["version"] == APPROVED_VERSION


@pytest.mark.parametrize("doc", list(legal.DOCUMENTS))
def test_each_legal_document_is_served_for_the_current_version(
    client: TestClient, doc: str
) -> None:
    response = client.get(f"/legal/{doc}")

    assert response.status_code == 200
    body = response.json()
    assert body["doc"] == doc
    assert body["version"] == APPROVED_VERSION
    assert body["media_type"] == "text/markdown"
    assert f"Version: `{APPROVED_VERSION}`" in body["content"]
    assert "DRAFT" not in body["content"]


def test_an_unknown_document_is_a_404_problem(client: TestClient) -> None:
    response = client.get("/legal/imprint")

    assert response.status_code == 404
    assert response.headers["content-type"].startswith("application/problem+json")


def test_a_version_without_shipped_text_is_a_404_not_an_old_text(
    client: TestClient, db: Engine
) -> None:
    version = f"test-{uuid.uuid4().hex[:8]}"
    publish(db, version)
    try:
        assert client.get("/legal/terms").status_code == 404
    finally:
        unpublish(db, version)


def test_a_new_terms_version_blocks_posting_until_the_user_accepts_it(
    client: TestClient, db: Engine
) -> None:
    email = new_email()
    register_verified(client, email)
    headers = {"Authorization": f"Bearer {login(client, email).json()['access_token']}"}
    assert client.post("/test/post", headers=headers).status_code == 204

    version = f"test-{uuid.uuid4().hex[:8]}"
    publish(db, version)
    try:
        blocked = client.post("/test/post", headers=headers)
        assert blocked.status_code == 403
        assert blocked.json()["type"].endswith("/terms-not-accepted")

        stale = client.post("/me/terms", json={"terms_version": DRAFT_VERSION}, headers=headers)
        assert stale.status_code == 409
        assert stale.json()["current_terms_version"] == version
        assert client.post("/test/post", headers=headers).status_code == 403

        assert (
            client.post("/me/terms", json={"terms_version": version}, headers=headers).status_code
            == 204
        )
        assert client.post("/test/post", headers=headers).status_code == 204
        # Accepting twice is harmless.
        assert (
            client.post("/me/terms", json={"terms_version": version}, headers=headers).status_code
            == 204
        )
    finally:
        unpublish(db, version)


def test_accepting_terms_needs_a_signed_in_user(client: TestClient) -> None:
    response = client.post("/me/terms", json={"terms_version": DRAFT_VERSION})

    assert response.status_code == 401
