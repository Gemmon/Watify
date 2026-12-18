"""Email and password accounts against a real database (#14).

Covers: registration with terms acceptance (stored per user and terms version), email
verification through the link the console mailer logs, login, refresh rotation for web
(cookie) and Android (body), refresh reuse revoking the token family, logout, password
reset, terms gating for posting, and HTTP 429 from the rate limits.
"""

import uuid
from collections.abc import Iterator, Mapping, Sequence
from http.cookies import SimpleCookie
from typing import Annotated, Any
from urllib.parse import parse_qs, urlparse

import httpx2 as httpx
import pytest
from fastapi import Depends, FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, text
from structlog.testing import capture_logs

from tests.conftest import make_client, make_settings
from tests.database import needs_database
from watify.accounts.deps import CurrentUser, require_current_terms
from watify.api import create_app

pytestmark = needs_database

PASSWORD = "Correct horse battery 1"
WEB_URL = "https://watify.test"
COOKIE = "watify_refresh"
PROXY_SECRET = "proxy-secret-for-tests-" + "x" * 20
ANDROID = {"X-Client": "android"}


@pytest.fixture
def auth_app(migrated_database_url: str) -> FastAPI:
    app = create_app(
        make_settings(
            database_url=migrated_database_url,
            public_web_url=WEB_URL,
            proxy_shared_secret=PROXY_SECRET,
        )
    )

    @app.post("/test/post", status_code=204)
    async def post_something(
        user: Annotated[CurrentUser, Depends(require_current_terms)],
    ) -> None:
        del user

    return app


@pytest.fixture
def client(auth_app: FastAPI) -> Iterator[TestClient]:
    # https, so the client would keep Secure cookies; tests pass the cookie explicitly,
    # because the browser path /api/auth is /auth behind the proxy.
    with make_client(auth_app, base_url="https://testserver") as test_client:
        yield test_client


def new_email() -> str:
    return f"user-{uuid.uuid4().hex[:12]}@example.com"


def current_terms(client: TestClient) -> str:
    response = client.get("/auth/terms")
    assert response.status_code == 200
    return response.json()["version"]


def sent_emails(logs: Sequence[Mapping[str, Any]]) -> list[Mapping[str, Any]]:
    return [entry for entry in logs if entry.get("event") == "email"]


def token_from(logs: Sequence[Mapping[str, Any]], page: str) -> str:
    """The token in the last link to `page` that the console mailer logged."""
    links: list[str] = [
        link for e in sent_emails(logs) for link in e["links"] if f"/{page}?" in link
    ]
    assert links, f"no {page} link was emailed"
    url = urlparse(links[-1])
    assert f"{url.scheme}://{url.netloc}" == WEB_URL
    return parse_qs(url.query)["token"][0]


def register(
    client: TestClient,
    email: str,
    password: str = PASSWORD,
    *,
    locale: str | None = None,
    accept_language: str = "",
) -> httpx.Response:
    return client.post(
        "/auth/register",
        headers={"Accept-Language": accept_language},
        json={
            "email": email,
            "password": password,
            "display_name": "Ada",
            "terms_version": current_terms(client),
            **({"locale": locale} if locale is not None else {}),
        },
    )


def register_verified(client: TestClient, email: str) -> None:
    with capture_logs() as logs:
        assert register(client, email).status_code == 202
    assert (
        client.post("/auth/verify", json={"token": token_from(logs, "verify-email")}).status_code
        == 204
    )


def login(client: TestClient, email: str, headers: dict[str, str] | None = None) -> httpx.Response:
    return client.post(
        "/auth/login", json={"email": email, "password": PASSWORD}, headers=headers or {}
    )


def refresh_cookie(response: httpx.Response) -> str:
    cookie = SimpleCookie()
    for header in response.headers.get_list("set-cookie"):
        cookie.load(header)
    return cookie[COOKIE].value


def web_refresh(client: TestClient, token: str) -> httpx.Response:
    return client.post("/auth/refresh", headers={"Cookie": f"{COOKIE}={token}"})


def android_refresh(client: TestClient, token: str) -> httpx.Response:
    return client.post("/auth/refresh", headers=ANDROID, json={"refresh_token": token})


def test_register_stores_terms_acceptance_and_verification_unlocks_login(
    client: TestClient, db: Engine
) -> None:
    email = new_email()
    version = current_terms(client)

    with capture_logs() as logs:
        response = register(client, email)

    assert response.status_code == 202
    with db.connect() as connection:
        accepted = connection.execute(
            text(
                "SELECT ta.terms_version FROM terms_acceptances AS ta "
                "JOIN users AS u ON u.id = ta.user_id WHERE u.email = :email"
            ),
            {"email": email},
        ).scalars()
        assert list(accepted) == [version]
        password_hash = connection.execute(
            text("SELECT password_hash FROM users WHERE email = :email"), {"email": email}
        ).scalar_one()
        assert password_hash.startswith("$argon2id$")
    (mail,) = sent_emails(logs)
    assert mail["to"] == email

    blocked = login(client, email)
    assert blocked.status_code == 403
    assert blocked.json()["type"].endswith("/email-not-verified")

    token = token_from(logs, "verify-email")
    assert client.post("/auth/verify", json={"token": token}).status_code == 204
    again = client.post("/auth/verify", json={"token": token})
    assert again.status_code == 400  # single use
    assert again.json()["type"].endswith("/invalid-token")

    assert login(client, email).status_code == 200


def test_register_refuses_a_terms_version_that_is_not_current(client: TestClient) -> None:
    response = client.post(
        "/auth/register",
        json={
            "email": new_email(),
            "password": PASSWORD,
            "display_name": "Ada",
            "terms_version": "1999-01-01-old",
        },
    )

    assert response.status_code == 409
    assert response.json()["current_terms_version"] == current_terms(client)


@pytest.mark.parametrize(
    ("locale", "accept_language", "subject"),
    [
        ("fr", "pl-PL,pl;q=0.9", "Confirme ton adresse e-mail sur Watify"),
        (None, "pl-PL,pl;q=0.9", "Potwierdź swój adres e-mail w Watify"),
        (None, "ja-JP", "Confirm your Watify email"),
    ],
)
def test_registration_uses_the_saved_locale_or_request_language(
    client: TestClient, db: Engine, locale: str | None, accept_language: str, subject: str
) -> None:
    email = new_email()
    with capture_logs() as logs:
        response = register(client, email, locale=locale, accept_language=accept_language)
    assert response.status_code == 202
    (mail,) = sent_emails(logs)
    assert mail["subject"] == subject
    with db.connect() as connection:
        assert (
            connection.execute(
                text("SELECT locale FROM users WHERE email = :email"), {"email": email}
            ).scalar_one()
            == locale
        )

    if locale is not None:
        with capture_logs() as logs:
            assert register(client, email, accept_language=accept_language).status_code == 202
        (mail,) = sent_emails(logs)
        assert mail["subject"] == subject


def test_register_rejects_an_unsupported_locale(client: TestClient) -> None:
    assert register(client, new_email(), locale="pl-PL").status_code == 422


def test_registering_a_taken_email_looks_the_same_and_notifies_the_owner(
    client: TestClient,
) -> None:
    email = new_email()
    register_verified(client, email)

    with capture_logs() as logs:
        response = register(client, email.upper(), password="Another password 2")

    assert response.status_code == 202
    assert response.json() == {"message": register(client, new_email()).json()["message"]}
    (notice,) = sent_emails(logs)
    assert "already has one" in notice["body"]
    assert login(client, email).status_code == 200  # the password did not change


def test_unknown_email_and_wrong_password_get_the_same_answer(client: TestClient) -> None:
    email = new_email()
    register_verified(client, email)

    wrong = client.post("/auth/login", json={"email": email, "password": "wrong password"})
    unknown = client.post("/auth/login", json={"email": new_email(), "password": PASSWORD})

    assert wrong.status_code == unknown.status_code == 401
    assert wrong.json()["detail"] == unknown.json()["detail"]


def test_web_login_sets_the_refresh_cookie_and_never_returns_it_in_the_body(
    client: TestClient,
) -> None:
    email = new_email()
    register_verified(client, email)

    response = login(client, email)

    assert response.status_code == 200
    body = response.json()
    assert set(body) == {"access_token", "token_type", "expires_in"}
    assert body["expires_in"] == 900
    (header,) = [h for h in response.headers.get_list("set-cookie") if h.startswith(COOKIE)]
    attributes = {part.strip().lower() for part in header.split(";")}
    assert {"httponly", "secure", "samesite=strict", "path=/api/auth"} <= attributes
    assert f"max-age={30 * 24 * 3600}" in attributes
    assert response.headers["Cache-Control"] == "no-store"


def test_access_token_opens_endpoints_that_need_current_terms(
    client: TestClient, db: Engine
) -> None:
    email = new_email()
    register_verified(client, email)
    access = login(client, email).json()["access_token"]

    assert client.post("/test/post").status_code == 401
    assert client.post("/test/post", headers={"Authorization": "Bearer junk"}).status_code == 401
    assert (
        client.post("/test/post", headers={"Authorization": f"Bearer {access}"}).status_code == 204
    )

    newer = f"test-{uuid.uuid4().hex[:8]}"
    with db.begin() as connection:
        connection.execute(
            text("INSERT INTO terms_versions (version, published_at) VALUES (:v, now())"),
            {"v": newer},
        )
    try:
        blocked = client.post("/test/post", headers={"Authorization": f"Bearer {access}"})
        assert blocked.status_code == 403
        assert blocked.json()["type"].endswith("/terms-not-accepted")
    finally:
        with db.begin() as connection:
            connection.execute(text("DELETE FROM terms_versions WHERE version = :v"), {"v": newer})


def test_web_refresh_rotates_and_reuse_revokes_the_family(client: TestClient) -> None:
    email = new_email()
    register_verified(client, email)
    first = refresh_cookie(login(client, email))

    rotated = web_refresh(client, first)
    assert rotated.status_code == 200
    assert "refresh_token" not in rotated.json()
    second = refresh_cookie(rotated)
    assert second != first

    third = refresh_cookie(web_refresh(client, second))

    reuse = web_refresh(client, first)  # a stolen, already used token comes back
    assert reuse.status_code == 401
    assert web_refresh(client, third).status_code == 401  # the whole family is revoked


def test_reuse_revokes_only_that_family(client: TestClient) -> None:
    email = new_email()
    register_verified(client, email)
    laptop = refresh_cookie(login(client, email))
    phone = login(client, email, headers=ANDROID).json()["refresh_token"]

    newer_laptop = refresh_cookie(web_refresh(client, laptop))
    assert web_refresh(client, laptop).status_code == 401

    assert web_refresh(client, newer_laptop).status_code == 401
    assert android_refresh(client, phone).status_code == 200


def test_android_gets_refresh_tokens_in_the_body_and_no_cookie(client: TestClient) -> None:
    email = new_email()
    register_verified(client, email)

    response = login(client, email, headers=ANDROID)

    assert response.status_code == 200
    assert response.headers.get_list("set-cookie") == []
    first = response.json()["refresh_token"]

    rotated = android_refresh(client, first)
    assert rotated.status_code == 200
    assert rotated.headers.get_list("set-cookie") == []
    second = rotated.json()["refresh_token"]
    assert second != first

    assert android_refresh(client, first).status_code == 401
    assert android_refresh(client, second).status_code == 401


def test_android_ignores_a_token_outside_the_body_and_web_ignores_one_in_it(
    client: TestClient,
) -> None:
    email = new_email()
    register_verified(client, email)
    android_token = login(client, email, headers=ANDROID).json()["refresh_token"]

    web_with_body = client.post("/auth/refresh", json={"refresh_token": android_token})
    assert web_with_body.status_code == 401
    assert client.post("/auth/refresh", headers=ANDROID).status_code == 401


def test_logout_revokes_the_sign_in_and_clears_the_cookie(client: TestClient) -> None:
    email = new_email()
    register_verified(client, email)
    token = refresh_cookie(login(client, email))

    response = client.post("/auth/logout", headers={"Cookie": f"{COOKIE}={token}"})

    assert response.status_code == 204
    (cleared,) = [h for h in response.headers.get_list("set-cookie") if h.startswith(COOKIE)]
    assert "max-age=0" in cleared.lower()
    assert web_refresh(client, token).status_code == 401

    phone = login(client, email, headers=ANDROID).json()["refresh_token"]
    out = client.post("/auth/logout", headers=ANDROID, json={"refresh_token": phone})
    assert out.status_code == 204
    assert android_refresh(client, phone).status_code == 401


def test_password_reset_sets_a_new_password_and_signs_out_everywhere(
    client: TestClient,
) -> None:
    email = new_email()
    register_verified(client, email)
    signed_in = login(client, email)
    session = refresh_cookie(signed_in)
    assert (
        client.patch(
            "/me",
            headers={"Authorization": f"Bearer {signed_in.json()['access_token']}"},
            json={"locale": "es"},
        ).status_code
        == 200
    )

    with capture_logs() as logs:
        forgot = client.post(
            "/auth/password/forgot", json={"email": email}, headers={"Accept-Language": "pl"}
        )
        unknown = client.post("/auth/password/forgot", json={"email": new_email()})
    assert forgot.status_code == 202
    assert unknown.status_code == 202
    (mail,) = sent_emails(logs)
    assert mail["subject"] == "Restablece tu contraseña de Watify"

    token = token_from(logs, "reset-password")
    new_password = "A brand new passphrase 3!"
    reset = client.post("/auth/password/reset", json={"token": token, "password": new_password})
    assert reset.status_code == 204

    assert login(client, email).status_code == 401
    assert (
        client.post("/auth/login", json={"email": email, "password": new_password}).status_code
        == 200
    )
    assert web_refresh(client, session).status_code == 401
    again = client.post("/auth/password/reset", json={"token": token, "password": "Xx1!" * 3})
    assert again.status_code == 400


def test_rate_limits_answer_429_per_email(client: TestClient) -> None:
    email = new_email()
    statuses = [
        client.post("/auth/password/forgot", json={"email": email}).status_code for _ in range(4)
    ]

    assert statuses == [202, 202, 202, 429]
    limited = client.post("/auth/password/forgot", json={"email": email})
    assert limited.headers["content-type"] == "application/problem+json"
    assert int(limited.headers["Retry-After"]) > 0


def test_login_is_limited_per_email(client: TestClient) -> None:
    email = new_email()
    statuses = [
        client.post("/auth/login", json={"email": email, "password": "wrong password"}).status_code
        for _ in range(11)
    ]

    assert statuses == [401] * 10 + [429]


def test_rate_limits_count_the_client_ip_the_proxy_vouches_for(client: TestClient) -> None:
    def forgot(ip: str, secret: str = PROXY_SECRET) -> int:
        return client.post(
            "/auth/password/forgot",
            json={"email": new_email()},
            headers={"X-Client-IP": ip, "X-Proxy-Secret": secret},
        ).status_code

    assert [forgot("203.0.113.1") for _ in range(5)] == [202] * 5
    assert forgot("203.0.113.1") == 429
    assert forgot("203.0.113.2") == 202  # another client behind the same proxy

    # Without the secret the header is ignored and the socket peer counts.
    assert [forgot("198.51.100.1", secret="wrong") for _ in range(5)] == [202] * 5
    assert forgot("198.51.100.2", secret="wrong") == 429
