"""Profile, avatar, email change and password change through the API (#16, D-029, D-059)."""

from collections.abc import Iterator, Mapping, Sequence
from typing import Any
from urllib.parse import parse_qs, urlparse
from uuid import UUID

import httpx2 as httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from pwdlib import PasswordHash
from pwdlib.hashers.argon2 import Argon2Hasher
from sqlalchemy import Engine, text
from structlog.testing import capture_logs

from tests.conftest import (
    bearer,
    create_user,
    make_client,
    make_settings,
    make_track,
    s3_settings,
    set_row,
)
from tests.database import needs_database
from watify.api import create_app
from watify.storage import Storage, avatar_key

pytestmark = needs_database

PROBLEMS = "https://watify.app/problems/"
PASSWORD = "Correct horse battery 1"
NEW_PASSWORD = "Another horse battery 2"
PASSWORD_HASH = PasswordHash((Argon2Hasher(),)).hash(PASSWORD)
WEB_URL = "https://watify.test"
ANDROID = {"X-Client": "android"}
PNG = b"\x89PNG\r\n\x1a\n" + bytes(200)
WEBP = b"RIFF\x00\x00\x00\x00WEBPVP8 " + bytes(100)


@pytest.fixture
def app(migrated_database_url: str) -> FastAPI:
    app = create_app(
        make_settings(
            database_url=migrated_database_url,
            public_web_url=WEB_URL,
            comment_blocked_words=["badword"],
            **s3_settings(),
        )
    )
    storage: Storage = app.state.storage
    storage.ensure_bucket()
    return app


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with make_client(app) as test_client:
        yield test_client


def storage_of(app: FastAPI) -> Storage:
    storage: Storage = app.state.storage
    return storage


def make_account(db: Engine) -> tuple[UUID, str]:
    user = create_user(db)
    set_row(
        db, "UPDATE users SET password_hash = :hash WHERE id = :id", id=user, hash=PASSWORD_HASH
    )
    with db.connect() as connection:
        email = connection.execute(
            text("SELECT email FROM users WHERE id = :id"), {"id": user}
        ).scalar_one()
    return user, str(email)


def scalar(db: Engine, sql: str, **params: object) -> Any:
    with db.connect() as connection:
        return connection.execute(text(sql), params).scalar_one()


def put(target: dict[str, Any], content: bytes, content_type: str | None = None) -> httpx.Response:
    headers = dict(target["headers"])
    if content_type is not None:
        headers["Content-Type"] = content_type
    return httpx.put(target["url"], content=content, headers=headers)


def upload_avatar(
    client: TestClient, headers: dict[str, str], content: bytes, content_type: str = "image/png"
) -> str:
    started = client.post("/me/avatar", json={"content_type": content_type}, headers=headers)
    assert started.status_code == 200, started.text
    target = started.json()["upload"]
    assert target["method"] == "PUT"
    assert put(target, content).status_code == 200
    return str(started.json()["avatar_id"])


def test_me_returns_the_own_profile(client: TestClient, app: FastAPI, db: Engine) -> None:
    user, email = make_account(db)
    response = client.get("/me", headers=bearer(app, user))
    assert response.status_code == 200
    me = response.json()
    assert me["id"] == str(user)
    assert me["email"] == email
    assert me["display_name"] == "Test user"
    assert me["bio"] is None
    assert me["avatar_url"] is None
    assert me["role"] == "user"
    assert me["has_password"] is True
    assert me["terms_accepted"] is True
    assert response.headers["cache-control"] == "no-store"

    newcomer = create_user(db, accept_terms=False)
    set_row(db, "UPDATE users SET password_hash = NULL WHERE id = :id", id=newcomer)
    me = client.get("/me", headers=bearer(app, newcomer)).json()
    assert me["has_password"] is False
    assert me["terms_accepted"] is False


def test_patch_changes_only_what_is_sent_and_reindexes_the_tracks(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    user, _ = make_account(db)
    make_track(db, user)
    headers = bearer(app, user)

    changed = client.patch(
        "/me", json={"display_name": "  New name ", "bio": " Hello there "}, headers=headers
    )
    assert changed.status_code == 200
    assert changed.json()["display_name"] == "New name"
    assert changed.json()["bio"] == "Hello there"
    reindex = (
        "SELECT count(*) FROM procrastinate_jobs "
        "WHERE task_name = 'search.reindex_owner_tracks' AND args->>'owner_id' = :id"
    )
    assert scalar(db, reindex, id=str(user)) == 1

    # Only the bio: the name stays and no new reindex job is queued.
    only_bio = client.patch("/me", json={"bio": "  "}, headers=headers)
    assert only_bio.json()["bio"] is None
    assert only_bio.json()["display_name"] == "New name"
    assert client.patch("/me", json={}, headers=headers).status_code == 200
    assert (
        client.patch("/me", json={"display_name": "New name"}, headers=headers).status_code == 200
    )
    assert scalar(db, reindex, id=str(user)) == 1

    assert client.patch("/me", json={"display_name": "  "}, headers=headers).status_code == 422
    assert client.patch("/me", json={"display_name": None}, headers=headers).status_code == 422
    assert client.patch("/me", json={"bio": "x" * 501}, headers=headers).status_code == 422
    assert client.patch("/me", json={"display_name": "Name"}).status_code == 401
    assert client.get("/me", headers=headers).json()["display_name"] == "New name"


def test_the_word_filter_covers_the_display_name_and_the_bio(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    user, _ = make_account(db)
    headers = bearer(app, user)
    for field in ("display_name", "bio"):
        refused = client.patch("/me", json={field: "A BADWORD here"}, headers=headers)
        assert refused.status_code == 422, field
    assert client.get("/me", headers=headers).json()["display_name"] == "Test user"


def test_patch_locale_round_trip_preserves_omitted_locale_and_can_clear_it(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    user = create_user(db)
    headers = bearer(app, user)
    assert client.get("/me", headers=headers).json()["locale"] is None

    changed = client.patch("/me", json={"locale": "de"}, headers=headers)
    assert changed.status_code == 200
    assert changed.json()["locale"] == "de"
    assert client.patch("/me", json={"bio": "Hello"}, headers=headers).json()["locale"] == "de"
    for invalid in ("it", "pl-PL", "DE", 1):
        assert client.patch("/me", json={"locale": invalid}, headers=headers).status_code == 422
    assert client.get("/me", headers=headers).json()["locale"] == "de"

    cleared = client.patch("/me", json={"locale": None}, headers=headers)
    assert cleared.status_code == 200
    assert cleared.json()["locale"] is None
    assert client.get("/me", headers=headers).json()["locale"] is None


def test_a_nul_character_is_a_422_not_a_500(client: TestClient, app: FastAPI, db: Engine) -> None:
    # Found by the Schemathesis contract run (#41): Postgres cannot store NUL in text.
    user, _ = make_account(db)
    headers = bearer(app, user)
    refused = client.patch("/me", json={"bio": "a\u0000b"}, headers=headers)
    assert refused.status_code == 422
    assert refused.headers["content-type"].startswith("application/problem+json")
    assert client.get("/me", headers=headers).json()["bio"] is None


def test_avatar_upload_replace_and_remove(client: TestClient, app: FastAPI, db: Engine) -> None:
    storage = storage_of(app)
    user, _ = make_account(db)
    headers = bearer(app, user)

    first = upload_avatar(client, headers, PNG)
    # Nothing changes until PATCH names the upload.
    assert client.get("/me", headers=headers).json()["avatar_url"] is None
    shown = client.patch("/me", json={"avatar_id": first}, headers=headers)
    assert shown.status_code == 200
    url = shown.json()["avatar_url"]
    assert url is not None
    assert shown.json()["avatar_url_expires_at"] is not None
    assert httpx.get(url).content == PNG

    # A second avatar replaces the first, whose object is deleted.
    second = upload_avatar(client, headers, WEBP, "image/webp")
    assert client.patch("/me", json={"avatar_id": second}, headers=headers).status_code == 200
    assert storage.head(avatar_key(str(user), first)) is None
    assert storage.head(avatar_key(str(user), second)) == len(WEBP)

    # null removes it.
    removed = client.patch("/me", json={"avatar_id": None}, headers=headers)
    assert removed.json()["avatar_url"] is None
    assert storage.head(avatar_key(str(user), second)) is None
    assert scalar(db, "SELECT avatar_key FROM users WHERE id = :id", id=user) is None


def test_avatar_rejections(client: TestClient, app: FastAPI, db: Engine) -> None:
    storage = storage_of(app)
    user, _ = make_account(db)
    other, _ = make_account(db)
    headers = bearer(app, user)

    started = client.post("/me/avatar", json={"content_type": "image/png"}, headers=headers)
    missing = started.json()["avatar_id"]
    refused = client.patch("/me", json={"avatar_id": missing}, headers=headers)
    assert refused.status_code == 409
    assert refused.json()["type"] == PROBLEMS + "avatar-not-uploaded"

    # A file that is not an image is discarded, whatever Content-Type said.
    fake = upload_avatar(client, headers, b"just some text, not an image at all")
    discarded = client.patch("/me", json={"avatar_id": fake}, headers=headers)
    assert discarded.status_code == 422
    assert storage.head(avatar_key(str(user), fake)) is None

    assert client.patch("/me", json={"avatar_id": "../x"}, headers=headers).status_code == 422
    assert (
        client.post("/me/avatar", json={"content_type": "image/gif"}, headers=headers).status_code
        == 422
    )

    # Another user's upload id names an object under their own prefix, which does not exist.
    theirs = upload_avatar(client, bearer(app, other), PNG)
    assert client.patch("/me", json={"avatar_id": theirs}, headers=headers).status_code == 409
    assert scalar(db, "SELECT avatar_key FROM users WHERE id = :id", id=user) is None


def sent_emails(logs: Sequence[Mapping[str, Any]]) -> list[Mapping[str, Any]]:
    return [entry for entry in logs if entry.get("event") == "email"]


def change_token(logs: Sequence[Mapping[str, Any]]) -> str:
    links: list[str] = [
        link
        for entry in sent_emails(logs)
        for link in entry["links"]
        if "/confirm-email-change?" in link
    ]
    assert links, "no confirmation link was emailed"
    url = urlparse(links[-1])
    assert f"{url.scheme}://{url.netloc}" == WEB_URL
    return parse_qs(url.query)["token"][0]


def test_email_change_takes_effect_only_after_the_new_address_confirms(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    user, old = make_account(db)
    headers = bearer(app, user)
    headers["Accept-Language"] = "pl"
    assert client.patch("/me", json={"locale": "de"}, headers=headers).status_code == 200
    new = "new-" + old

    wrong = client.post(
        "/me/email", json={"new_email": new, "password": "Nope nope 1!"}, headers=headers
    )
    assert wrong.status_code == 403
    assert wrong.json()["type"] == PROBLEMS + "wrong-password"
    assert (
        client.post(
            "/me/email", json={"new_email": old.upper(), "password": PASSWORD}, headers=headers
        ).status_code
        == 422
    )

    with capture_logs() as logs:
        asked = client.post(
            "/me/email", json={"new_email": new, "password": PASSWORD}, headers=headers
        )
    assert asked.status_code == 202
    (confirmation,) = sent_emails(logs)
    assert confirmation["to"] == new
    assert confirmation["subject"] == "Bestätige deine neue E-Mail-Adresse bei Watify"
    token = change_token(logs)

    # Until the link is used the old address still signs in and stays on the account.
    assert client.get("/me", headers=headers).json()["email"] == old
    assert client.post("/auth/login", json={"email": old, "password": PASSWORD}).status_code == 200
    assert client.post("/auth/login", json={"email": new, "password": PASSWORD}).status_code == 401

    with capture_logs() as logs:
        confirmed = client.post(
            "/auth/email/confirm", json={"token": token}, headers={"Accept-Language": "es"}
        )
    assert confirmed.status_code == 204
    (notice,) = sent_emails(logs)
    assert notice["to"] == old
    assert notice["subject"] == "Deine E-Mail-Adresse bei Watify wurde geändert"
    assert client.get("/me", headers=headers).json()["email"] == new
    assert client.post("/auth/login", json={"email": new, "password": PASSWORD}).status_code == 200
    assert client.post("/auth/login", json={"email": old, "password": PASSWORD}).status_code == 401

    again = client.post("/auth/email/confirm", json={"token": token})
    assert again.status_code == 400
    assert again.json()["type"] == PROBLEMS + "invalid-token"


def test_a_newer_request_voids_the_older_link(client: TestClient, app: FastAPI, db: Engine) -> None:
    user, old = make_account(db)
    headers = bearer(app, user)
    tokens: list[str] = []
    for prefix in ("first-", "second-"):
        with capture_logs() as logs:
            assert (
                client.post(
                    "/me/email",
                    json={"new_email": prefix + old, "password": PASSWORD},
                    headers=headers,
                ).status_code
                == 202
            )
        tokens.append(change_token(logs))
    assert client.post("/auth/email/confirm", json={"token": tokens[0]}).status_code == 400
    assert client.post("/auth/email/confirm", json={"token": tokens[1]}).status_code == 204
    assert client.get("/me", headers=headers).json()["email"] == "second-" + old


def test_a_taken_address_gets_the_same_answer_and_a_notice_instead_of_a_link(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    user, _ = make_account(db)
    recipient, taken = make_account(db)
    assert (
        client.patch("/me", json={"locale": "pl"}, headers=bearer(app, recipient)).status_code
        == 200
    )
    with capture_logs() as logs:
        asked = client.post(
            "/me/email", json={"new_email": taken, "password": PASSWORD}, headers=bearer(app, user)
        )
    assert asked.status_code == 202
    emails = sent_emails(logs)
    (notice,) = emails
    assert notice["to"] == taken
    assert notice["subject"] == "Ktoś próbował założyć konto z Twoim adresem e-mail"
    assert all("/confirm-email-change?" not in link for link in notice["links"])
    assert (
        scalar(
            db,
            "SELECT count(*) FROM email_tokens WHERE user_id = :id AND purpose = 'email_change'",
            id=user,
        )
        == 0
    )


def test_an_address_registered_after_the_link_was_sent_is_refused(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    user, old = make_account(db)
    new = "late-" + old
    with capture_logs() as logs:
        assert (
            client.post(
                "/me/email",
                json={"new_email": new, "password": PASSWORD},
                headers=bearer(app, user),
            ).status_code
            == 202
        )
    token = change_token(logs)
    set_row(
        db,
        "INSERT INTO users (email, display_name) VALUES (:e, 'Squatter')",
        e=new,
    )
    assert client.post("/auth/email/confirm", json={"token": token}).status_code == 400
    assert client.get("/me", headers=bearer(app, user)).json()["email"] == old


def test_password_change_signs_out_everywhere_and_starts_a_new_session(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    _user, email = make_account(db)
    first = client.post(
        "/auth/login", json={"email": email, "password": PASSWORD}, headers=ANDROID
    ).json()
    headers = {"Authorization": f"Bearer {first['access_token']}"}

    wrong = client.post(
        "/me/password",
        json={"current_password": "Nope nope 1!", "new_password": NEW_PASSWORD},
        headers=headers,
    )
    assert wrong.status_code == 403
    assert wrong.json()["type"] == PROBLEMS + "wrong-password"
    weak = client.post(
        "/me/password",
        json={"current_password": PASSWORD, "new_password": "short"},
        headers=headers,
    )
    assert weak.status_code == 422

    changed = client.post(
        "/me/password",
        json={"current_password": PASSWORD, "new_password": NEW_PASSWORD},
        headers={**headers, **ANDROID},
    )
    assert changed.status_code == 200, changed.text
    assert changed.json()["refresh_token"]
    assert changed.json()["access_token"]

    # The old password and the old refresh token no longer work; the new ones do.
    assert (
        client.post(
            "/auth/refresh", json={"refresh_token": first["refresh_token"]}, headers=ANDROID
        ).status_code
        == 401
    )
    assert (
        client.post("/auth/login", json={"email": email, "password": PASSWORD}).status_code == 401
    )
    assert (
        client.post("/auth/login", json={"email": email, "password": NEW_PASSWORD}).status_code
        == 200
    )
    assert (
        client.post(
            "/auth/refresh",
            json={"refresh_token": changed.json()["refresh_token"]},
            headers=ANDROID,
        ).status_code
        == 200
    )


def test_an_account_without_a_password_cannot_change_email_or_password(
    client: TestClient, app: FastAPI, db: Engine
) -> None:
    user = create_user(db)
    headers = bearer(app, user)
    for path, body in (
        ("/me/email", {"new_email": "x-" + "a@example.com", "password": PASSWORD}),
        ("/me/password", {"current_password": PASSWORD, "new_password": NEW_PASSWORD}),
    ):
        refused = client.post(path, json=body, headers=headers)
        assert refused.status_code == 403
        assert refused.json()["type"] == PROBLEMS + "password-required"


def test_the_export_is_limited_per_user(client: TestClient, app: FastAPI, db: Engine) -> None:
    user, _ = make_account(db)
    headers = bearer(app, user)
    statuses = [client.get("/me/export", headers=headers).status_code for _ in range(6)]
    assert statuses == [200] * 5 + [429]
