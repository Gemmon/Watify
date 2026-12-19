"""Google sign-in against a real database (#15, D-010), with Google mocked (`FakeGoogle`).

Covers the account rules (link a verified account, take over an unverified one, create a new
one without terms, refuse banned identities, banned and deleted accounts, two first sign-ins
at once, and D-101: match by email only when Google runs the mailbox), the web flow (start,
callback and every redirect code), the Android endpoint, rate limits and an unconfigured
server.
"""

import asyncio
import uuid
from collections.abc import Iterator
from http.cookies import SimpleCookie
from typing import Annotated, Any
from urllib.parse import parse_qs, urlsplit

import httpx2 as httpx
import pytest
from fastapi import Depends, FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine
from structlog.testing import capture_logs

from tests.conftest import BACKEND_OPTIONS, make_client, make_settings, set_row
from tests.database import needs_database
from tests.fake_google import (
    ANDROID_CLIENT_ID,
    WEB_CLIENT_ID,
    WEB_CLIENT_SECRET,
    WORKSPACE_DOMAIN,
    FakeGoogle,
)
from tests.integration.test_auth import PASSWORD, WEB_URL, current_terms, register, token_from
from watify.accounts import google, service
from watify.accounts.deps import CurrentUser, require_current_terms
from watify.accounts.tokens import AccessTokenSigner
from watify.api import create_app

pytestmark = needs_database

ANDROID = {"X-Client": "android"}
REFRESH = "watify_refresh"
FLOW = "watify_google"
CALLBACK = f"{WEB_URL}/api/auth/google/callback"


@pytest.fixture
def fake() -> FakeGoogle:
    return FakeGoogle()


def _app(database_url: str, fake: FakeGoogle | None) -> FastAPI:
    google_settings: dict[str, Any] = (
        {
            "google_web_client_id": WEB_CLIENT_ID,
            "google_web_client_secret": WEB_CLIENT_SECRET,
            "google_android_client_id": ANDROID_CLIENT_ID,
        }
        if fake
        else {}
    )
    app = create_app(
        make_settings(database_url=database_url, public_web_url=WEB_URL, **google_settings)
    )
    if fake is not None:
        app.state.google = fake.client()

    @app.post("/test/post", status_code=204)
    async def post_something(
        user: Annotated[CurrentUser, Depends(require_current_terms)],
    ) -> None:
        del user

    return app


@pytest.fixture
def google_app(migrated_database_url: str, fake: FakeGoogle) -> FastAPI:
    return _app(migrated_database_url, fake)


@pytest.fixture
def client(google_app: FastAPI) -> Iterator[TestClient]:
    with make_client(google_app, base_url="https://testserver") as test_client:
        yield test_client


def new_email() -> str:
    """A Gmail address: Google is authoritative for it (D-101)."""
    return f"user-{uuid.uuid4().hex[:12]}@gmail.com"


def foreign_email() -> str:
    """An address Google does not run: its `email_verified` proves nothing today (D-101)."""
    return f"user-{uuid.uuid4().hex[:12]}@example.com"


def workspace_email() -> str:
    return f"user-{uuid.uuid4().hex[:12]}@{WORKSPACE_DOMAIN}"


def new_subject() -> str:
    return str(uuid.uuid4().int)[:21]


def android_sign_in(client: TestClient, token: str, **headers: str) -> httpx.Response:
    return client.post(
        "/auth/google/token", json={"id_token": token}, headers={**ANDROID, **headers}
    )


def cookies_of(response: httpx.Response) -> SimpleCookie:
    cookie = SimpleCookie()
    for header in response.headers.get_list("set-cookie"):
        cookie.load(header)
    return cookie


def location(response: httpx.Response) -> tuple[str, dict[str, str]]:
    url = urlsplit(response.headers["location"])
    return url.path, {k: v[0] for k, v in parse_qs(url.query).items()}


def start(client: TestClient, next_page: str | None = None) -> tuple[str, dict[str, str]]:
    """Run start; returns the flow cookie and the query Google would receive."""
    params = {"next": next_page} if next_page is not None else {}
    response = client.get("/auth/google/start", params=params, follow_redirects=False)
    assert response.status_code == 302
    _, query = location(response)
    return cookies_of(response)[FLOW].value, query


def callback(client: TestClient, flow_cookie: str | None, **params: str) -> httpx.Response:
    headers = {"Cookie": f"{FLOW}={flow_cookie}"} if flow_cookie is not None else {}
    return client.get(
        "/auth/google/callback", params=params, headers=headers, follow_redirects=False
    )


def web_sign_in(
    client: TestClient, fake: FakeGoogle, next_page: str | None = None, **claims: Any
) -> httpx.Response:
    flow_cookie, query = start(client, next_page)
    fake.next_id_token = fake.id_token(nonce=query["nonce"], **claims)
    return callback(client, flow_cookie, code="google-code", state=query["state"])


def assert_login_error(response: httpx.Response, code: str) -> None:
    assert response.status_code == 302
    assert location(response) == ("/login", {"google_error": code})
    assert response.headers["cache-control"] == "no-store"


def user_row(db: Engine, email: str) -> Any:
    with db.connect() as connection:
        return connection.execute(
            text(
                "SELECT id, password_hash, email_verified_at, display_name, locale FROM users "
                "WHERE email = CAST(:email AS citext)"
            ),
            {"email": email},
        ).one()


def identities(db: Engine, user_id: uuid.UUID) -> list[str]:
    with db.connect() as connection:
        return list(
            connection.execute(
                text("SELECT subject FROM auth_identities WHERE user_id = :id"), {"id": user_id}
            ).scalars()
        )


# --- account rules (through the Android endpoint) -----------------------------------------


def test_a_first_google_sign_in_creates_an_account_without_terms(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email, subject = new_email(), new_subject()
    response = android_sign_in(
        client,
        fake.id_token(email=email, sub=subject, name="  Ada   Lovelace  "),
        **{"Accept-Language": "pl-PL,pl;q=0.9"},
    )

    assert response.status_code == 200, response.text
    body = response.json()
    assert body["new_account"] is True
    assert body["refresh_token"] and body["access_token"]
    assert response.headers["cache-control"] == "no-store"
    assert response.headers.get_list("set-cookie") == []
    user = user_row(db, email)
    assert user.password_hash is None
    assert user.email_verified_at is not None
    assert user.display_name == "Ada Lovelace"
    assert user.locale == "pl"
    assert identities(db, user.id) == [subject]

    auth = {"Authorization": f"Bearer {body['access_token']}"}
    refused = client.post("/test/post", headers=auth)
    assert refused.status_code == 403
    assert refused.json()["type"].endswith("/terms-not-accepted")
    accepted = client.post("/me/terms", headers=auth, json={"terms_version": current_terms(client)})
    assert accepted.status_code == 204
    assert client.post("/test/post", headers=auth).status_code == 204

    again = android_sign_in(client, fake.id_token(email=email, sub=subject))
    assert again.status_code == 200
    assert again.json()["new_account"] is False


def test_a_new_account_without_a_name_takes_the_email_local_part(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email = new_email()
    response = android_sign_in(client, fake.id_token(email=email, sub=new_subject(), name=" "))
    assert response.status_code == 200
    assert user_row(db, email).display_name == email.partition("@")[0]
    assert user_row(db, email).locale is None


def test_google_links_to_an_account_whose_email_is_verified(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email, subject = new_email(), new_subject()
    with capture_logs() as logs:
        assert register(client, email).status_code == 202
    assert (
        client.post("/auth/verify", json={"token": token_from(logs, "verify-email")}).status_code
        == 204
    )
    before = user_row(db, email)
    phone = client.post(
        "/auth/login", json={"email": email, "password": PASSWORD}, headers=ANDROID
    ).json()["refresh_token"]

    response = android_sign_in(client, fake.id_token(email=email.upper(), sub=subject))

    assert response.status_code == 200
    assert response.json()["new_account"] is False
    after = user_row(db, email)
    assert after.id == before.id
    assert after.password_hash == before.password_hash
    assert identities(db, after.id) == [subject]
    # Linking signs nobody out, and the password still works.
    refreshed = client.post("/auth/refresh", headers=ANDROID, json={"refresh_token": phone})
    assert refreshed.status_code == 200
    login = client.post("/auth/login", json={"email": email, "password": PASSWORD})
    assert login.status_code == 200


def test_google_takes_over_an_account_whose_email_was_never_confirmed(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email, subject = new_email(), new_subject()
    with capture_logs() as logs:
        assert register(client, email).status_code == 202
        assert client.post("/auth/password/forgot", json={"email": email}).status_code == 202
    squatter = user_row(db, email)
    verify_token = token_from(logs, "verify-email")
    reset_token = token_from(logs, "reset-password")
    set_row(
        db,
        "INSERT INTO email_tokens (user_id, purpose, token_hash, new_email, expires_at) "
        "VALUES (:id, 'email_change', :hash, :new, now() + interval '1 day')",
        id=squatter.id,
        hash=uuid.uuid4().bytes,
        new=new_email(),
    )
    for family in (uuid.uuid4(), uuid.uuid4()):
        set_row(
            db,
            "INSERT INTO refresh_tokens (user_id, token_hash, family_id, expires_at) "
            "VALUES (:id, :hash, :family, now() + interval '30 days')",
            id=squatter.id,
            hash=uuid.uuid4().bytes,
            family=family,
        )

    response = android_sign_in(client, fake.id_token(email=email, sub=subject))

    assert response.status_code == 200
    assert response.json()["new_account"] is False
    owner = user_row(db, email)
    assert owner.id == squatter.id
    assert owner.password_hash is None
    assert owner.email_verified_at is not None
    assert identities(db, owner.id) == [subject]
    with db.connect() as connection:
        live_families = connection.execute(
            text(
                "SELECT count(DISTINCT family_id) FROM refresh_tokens "
                "WHERE user_id = :id AND revoked_at IS NULL"
            ),
            {"id": owner.id},
        ).scalar_one()
        live_links = connection.execute(
            text("SELECT count(*) FROM email_tokens WHERE user_id = :id AND used_at IS NULL"),
            {"id": owner.id},
        ).scalar_one()
    assert live_families == 1  # only the sign-in that just happened
    assert live_links == 0
    # The squatter's password and emailed links are dead.
    assert (
        client.post("/auth/login", json={"email": email, "password": PASSWORD}).status_code == 401
    )
    assert client.post("/auth/verify", json={"token": verify_token}).status_code == 400
    reset = client.post(
        "/auth/password/reset", json={"token": reset_token, "password": "Another good pass 2"}
    )
    assert reset.status_code == 400


# --- D-101: Google must run the mailbox before the email picks an account ----------------


def count_users(db: Engine, email: str) -> int:
    with db.connect() as connection:
        return connection.execute(
            text("SELECT count(*) FROM users WHERE email = CAST(:e AS citext)"), {"e": email}
        ).scalar_one()


def assert_not_authoritative(response: httpx.Response) -> None:
    assert response.status_code == 403
    assert response.json()["type"].endswith("/google-email-not-authoritative")
    assert response.headers["cache-control"] == "no-store"
    assert "refresh_token" not in response.json()


def test_a_foreign_email_never_links_to_a_verified_account(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email = foreign_email()
    with capture_logs() as logs:
        assert register(client, email).status_code == 202
    assert (
        client.post("/auth/verify", json={"token": token_from(logs, "verify-email")}).status_code
        == 204
    )
    before = user_row(db, email)

    android = android_sign_in(client, fake.id_token(email=email, sub=new_subject()))
    web = web_sign_in(client, fake, email=email.upper(), sub=new_subject())

    assert_not_authoritative(android)
    assert_login_error(web, "email_not_authoritative")
    assert REFRESH not in cookies_of(web)
    assert user_row(db, email) == before
    assert identities(db, before.id) == []
    login = client.post("/auth/login", json={"email": email, "password": PASSWORD})
    assert login.status_code == 200


def test_a_foreign_email_never_takes_over_an_unverified_account(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email = foreign_email()
    with capture_logs() as logs:
        assert register(client, email).status_code == 202
    verify_token = token_from(logs, "verify-email")
    before = user_row(db, email)
    set_row(
        db,
        "INSERT INTO refresh_tokens (user_id, token_hash, family_id, expires_at) "
        "VALUES (:id, :hash, :family, now() + interval '30 days')",
        id=before.id,
        hash=uuid.uuid4().bytes,
        family=uuid.uuid4(),
    )

    android = android_sign_in(client, fake.id_token(email=email, sub=new_subject()))
    web = web_sign_in(client, fake, email=email, sub=new_subject())

    assert_not_authoritative(android)
    assert_login_error(web, "email_not_authoritative")
    after = user_row(db, email)
    assert after == before
    assert after.password_hash is not None
    assert after.email_verified_at is None
    assert identities(db, after.id) == []
    with db.connect() as connection:
        live_families = connection.execute(
            text("SELECT count(*) FROM refresh_tokens WHERE user_id = :id AND revoked_at IS NULL"),
            {"id": after.id},
        ).scalar_one()
    assert live_families == 1
    # The owner's emailed link still works: nothing was taken over.
    assert client.post("/auth/verify", json={"token": verify_token}).status_code == 204


def test_a_foreign_email_without_an_account_creates_none(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email = foreign_email()

    android = android_sign_in(client, fake.id_token(email=email, sub=new_subject()))
    web = web_sign_in(client, fake, email=email, sub=new_subject())

    assert_not_authoritative(android)
    assert_login_error(web, "email_not_authoritative")
    assert count_users(db, email) == 0


def test_the_answer_does_not_say_whether_the_email_has_an_account(
    client: TestClient, fake: FakeGoogle
) -> None:
    taken = foreign_email()
    assert register(client, taken).status_code == 202

    with_account = android_sign_in(client, fake.id_token(email=taken, sub=new_subject())).json()
    without = android_sign_in(
        client, fake.id_token(email=foreign_email(), sub=new_subject())
    ).json()

    for body in (with_account, without):
        body.pop("request_id", None)
    assert with_account == without


def test_an_identity_linked_before_signs_in_whatever_its_email(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email, subject = foreign_email(), new_subject()
    with capture_logs() as logs:
        assert register(client, email).status_code == 202
    assert (
        client.post("/auth/verify", json={"token": token_from(logs, "verify-email")}).status_code
        == 204
    )
    owner = user_row(db, email)
    set_row(
        db,
        "INSERT INTO auth_identities (user_id, provider, subject) VALUES (:id, 'google', :sub)",
        id=owner.id,
        sub=subject,
    )

    android = android_sign_in(client, fake.id_token(email=email, sub=subject))
    # Matched by `sub`, never by email: another foreign address changes nothing.
    moved = android_sign_in(client, fake.id_token(email=foreign_email(), sub=subject))
    web = web_sign_in(client, fake, email=email, sub=subject)

    assert android.status_code == 200 and android.json()["new_account"] is False
    assert moved.status_code == 200
    assert location(web)[1] == {"google": "signed-in"}
    for response in (android, moved):
        assert response.json()["access_token"]
    assert identities(db, owner.id) == [subject]


def test_a_workspace_email_whose_domain_is_the_hosted_domain_links_as_before(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email, subject = workspace_email(), new_subject()
    with capture_logs() as logs:
        assert register(client, email).status_code == 202
    assert (
        client.post("/auth/verify", json={"token": token_from(logs, "verify-email")}).status_code
        == 204
    )
    before = user_row(db, email)

    other = android_sign_in(
        client, fake.id_token(email=email, sub=new_subject(), hd="other.example.com")
    )
    linked = android_sign_in(
        client, fake.id_token(email=email, sub=subject, hd=WORKSPACE_DOMAIN.upper())
    )

    assert_not_authoritative(other)
    assert linked.status_code == 200
    assert linked.json()["new_account"] is False
    assert user_row(db, email).id == before.id
    assert identities(db, before.id) == [subject]


def test_a_new_workspace_account_is_created_when_google_runs_the_domain(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email = workspace_email()
    response = web_sign_in(client, fake, email=email, sub=new_subject(), hd=WORKSPACE_DOMAIN)
    assert location(response)[1] == {"google": "new-account"}
    assert count_users(db, email) == 1


def test_a_banned_identity_cannot_sign_in_with_google(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email = new_email()
    set_row(
        db,
        "INSERT INTO banned_identities (email_sha256, reason, strike_count) "
        "VALUES (:sha, 'ban', 0)",
        sha=service.normalised_email_sha256(email),
    )

    response = android_sign_in(client, fake.id_token(email=email.upper(), sub=new_subject()))

    assert response.status_code == 403
    body = response.json()
    assert body["type"].endswith("/account-banned")
    assert body["banned_until"] is None
    with db.connect() as connection:
        assert (
            connection.execute(
                text("SELECT count(*) FROM users WHERE email = CAST(:e AS citext)"), {"e": email}
            ).scalar_one()
            == 0
        )
    web = web_sign_in(client, fake, email=email, sub=new_subject())
    assert_login_error(web, "banned")


def test_a_banned_account_cannot_sign_in_with_google(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email, subject = new_email(), new_subject()
    assert android_sign_in(client, fake.id_token(email=email, sub=subject)).status_code == 200
    user_id = user_row(db, email).id
    set_row(
        db, "UPDATE users SET status = 'banned', banned_until = NULL WHERE id = :id", id=user_id
    )

    response = android_sign_in(client, fake.id_token(email=email, sub=subject))

    assert response.status_code == 403
    assert response.json()["type"].endswith("/account-banned")
    assert set(response.json()) >= {"banned_until", "reason"}
    assert_login_error(web_sign_in(client, fake, email=email, sub=subject), "banned")


def test_an_expired_suspension_lifts_on_google_sign_in(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email, subject = new_email(), new_subject()
    assert android_sign_in(client, fake.id_token(email=email, sub=subject)).status_code == 200
    set_row(
        db,
        "UPDATE users SET status = 'banned', banned_until = now() - interval '1 minute' "
        "WHERE email = CAST(:e AS citext)",
        e=email,
    )
    assert android_sign_in(client, fake.id_token(email=email, sub=subject)).status_code == 200


def test_an_account_being_deleted_refuses_google_sign_in(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email, subject = new_email(), new_subject()
    assert android_sign_in(client, fake.id_token(email=email, sub=subject)).status_code == 200
    user_id = user_row(db, email).id
    set_row(db, "UPDATE users SET status = 'deleted' WHERE id = :id", id=user_id)

    by_identity = android_sign_in(client, fake.id_token(email=email, sub=subject))
    by_email = android_sign_in(client, fake.id_token(email=email, sub=new_subject()))

    assert by_identity.status_code == 409
    assert by_email.status_code == 409
    assert_login_error(web_sign_in(client, fake, email=email, sub=subject), "failed")

    # Once the deletion job removes the row, its identity goes too, and Google starts afresh.
    set_row(db, "DELETE FROM users WHERE id = :id", id=user_id)
    assert identities(db, user_id) == []
    fresh = android_sign_in(client, fake.id_token(email=email, sub=subject))
    assert fresh.status_code == 200
    assert fresh.json()["new_account"] is True


def test_a_google_only_account_gets_password_required_where_a_password_is_asked(
    client: TestClient, fake: FakeGoogle
) -> None:
    body = android_sign_in(client, fake.id_token(email=new_email(), sub=new_subject())).json()
    auth = {"Authorization": f"Bearer {body['access_token']}", **ANDROID}

    me = client.get("/me", headers=auth)
    change = client.post(
        "/me/password",
        headers=auth,
        json={"current_password": "anything", "new_password": "A new good pass 3"},
    )
    delete = client.request("DELETE", "/me", headers=auth, json={"password": "anything"})

    assert me.status_code == 200 and me.json()["has_password"] is False
    assert change.status_code == 403 and change.json()["type"].endswith("/password-required")
    assert delete.status_code == 403 and delete.json()["type"].endswith("/password-required")


def test_two_first_sign_ins_at_once_end_in_one_account(
    migrated_database_url: str, fake: FakeGoogle
) -> None:
    email, subject = new_email(), new_subject()
    signer = AccessTokenSigner(keys={"k": "k" * 32}, active_kid="k")
    url = migrated_database_url.replace("postgresql://", "postgresql+psycopg://", 1)

    async def both() -> list[service.GoogleSignIn]:
        engine = create_async_engine(url)
        sessions = async_sessionmaker[AsyncSession](engine, expire_on_commit=False)

        async def one() -> service.GoogleSignIn:
            async with sessions() as session:
                return await service.google_sign_in(
                    session,
                    signer,
                    subject=subject,
                    email=email,
                    hosted_domain=None,
                    name=None,
                    locale=None,
                )

        try:
            return list(await asyncio.gather(one(), one()))
        finally:
            await engine.dispose()

    with asyncio.Runner(**BACKEND_OPTIONS) as runner:
        results = runner.run(both())

    assert len({result.issued.user_id for result in results}) == 1
    assert sorted(result.new_account for result in results) == [False, True]


# --- the Android endpoint -----------------------------------------------------------------


def test_the_android_endpoint_needs_the_android_client_header(
    client: TestClient, fake: FakeGoogle
) -> None:
    token = fake.id_token(email=new_email(), sub=new_subject())
    web = client.post("/auth/google/token", json={"id_token": token})
    with_cookie = android_sign_in(client, token, Cookie=f"{REFRESH}=x")

    assert web.status_code == 400
    assert with_cookie.status_code == 400


@pytest.mark.parametrize(
    ("claims", "status", "kind"),
    [
        ({"aud": "another-app"}, 401, "google-token-invalid"),
        ({"exp": 1_000_000_000, "iat": 999_999_000}, 401, "google-token-invalid"),
        ({"email_verified": False}, 403, "google-email-not-verified"),
    ],
)
def test_the_android_endpoint_explains_a_refused_token(
    client: TestClient, fake: FakeGoogle, claims: dict[str, Any], status: int, kind: str
) -> None:
    response = android_sign_in(
        client, fake.id_token(email=new_email(), sub=new_subject(), **claims)
    )
    assert response.status_code == status
    assert response.json()["type"].endswith(f"/{kind}")
    assert response.headers["cache-control"] == "no-store"


def test_the_android_endpoint_accepts_the_android_client_id(
    client: TestClient, fake: FakeGoogle
) -> None:
    token = fake.id_token(email=new_email(), sub=new_subject(), aud=ANDROID_CLIENT_ID)
    assert android_sign_in(client, token).status_code == 200


def test_google_unreachable_answers_503(client: TestClient, fake: FakeGoogle) -> None:
    fake.jwks_status = 500
    response = android_sign_in(client, fake.id_token(email=new_email(), sub=new_subject()))
    assert response.status_code == 503
    assert response.json()["type"].endswith("/google-unavailable")


def test_android_sign_in_is_rate_limited(client: TestClient, fake: FakeGoogle) -> None:
    token = fake.id_token(aud="another-app")
    statuses = [android_sign_in(client, token).status_code for _ in range(31)]
    assert statuses[:30] == [401] * 30
    assert statuses[30] == 429


# --- the web flow -------------------------------------------------------------------------


def test_start_sets_the_flow_cookie_and_sends_the_browser_to_google(client: TestClient) -> None:
    response = client.get(
        "/auth/google/start", params={"next": "/tracks/1?tab=comments"}, follow_redirects=False
    )

    assert response.status_code == 302
    assert response.headers["cache-control"] == "no-store"
    url = urlsplit(response.headers["location"])
    assert f"{url.scheme}://{url.netloc}{url.path}" == google.AUTHORIZE_URL
    query = {k: v[0] for k, v in parse_qs(url.query).items()}
    assert query["client_id"] == WEB_CLIENT_ID
    assert query["redirect_uri"] == CALLBACK
    assert query["response_type"] == "code"
    assert query["scope"] == "openid email profile"
    assert query["code_challenge_method"] == "S256"
    assert query["prompt"] == "select_account"
    assert query["state"] and query["nonce"] and query["code_challenge"]
    (header,) = [h for h in response.headers.get_list("set-cookie") if h.startswith(FLOW)]
    attributes = {part.strip().lower() for part in header.split(";")[1:]}
    assert {"httponly", "secure", "samesite=lax", "path=/api/auth/google", "max-age=600"} <= (
        attributes
    )


def test_start_keeps_a_safe_next_and_drops_an_unsafe_one(
    client: TestClient, fake: FakeGoogle
) -> None:
    safe = web_sign_in(client, fake, "/tracks/1?tab=comments", email=new_email(), sub=new_subject())
    unsafe = web_sign_in(client, fake, "//evil.example.com/", email=new_email(), sub=new_subject())

    assert location(safe) == ("/tracks/1", {"tab": "comments", "google": "new-account"})
    assert location(unsafe) == ("/", {"google": "new-account"})


def test_the_callback_signs_in_sets_the_refresh_cookie_and_clears_the_flow(
    client: TestClient, fake: FakeGoogle, db: Engine
) -> None:
    email, subject = new_email(), new_subject()
    flow_cookie, query = start(client, "/library")
    fake.next_id_token = fake.id_token(nonce=query["nonce"], email=email, sub=subject)

    response = callback(client, flow_cookie, code="google-code", state=query["state"])

    assert response.status_code == 302, response.text
    assert location(response) == ("/library", {"google": "new-account"})
    assert response.headers["cache-control"] == "no-store"
    (exchange,) = fake.token_requests
    assert exchange["code"] == "google-code"
    assert exchange["redirect_uri"] == CALLBACK
    assert google.code_challenge(exchange["code_verifier"]) == query["code_challenge"]
    headers = response.headers.get_list("set-cookie")
    (refresh,) = [h for h in headers if h.startswith(REFRESH)]
    assert {"httponly", "secure", "samesite=strict", "path=/api/auth"} <= {
        part.strip().lower() for part in refresh.split(";")[1:]
    }
    (cleared,) = [h for h in headers if h.startswith(FLOW)]
    assert "path=/api/auth/google" in cleared.lower() and "max-age=0" in cleared.lower()
    assert identities(db, user_row(db, email).id) == [subject]

    token = cookies_of(response)[REFRESH].value
    assert client.post("/auth/refresh", headers={"Cookie": f"{REFRESH}={token}"}).status_code == 200
    again = web_sign_in(client, fake, email=email, sub=subject)
    assert location(again) == ("/", {"google": "signed-in"})


def test_a_flow_cookie_is_no_bearer_token(client: TestClient) -> None:
    flow_cookie, _ = start(client)
    response = client.get("/me", headers={"Authorization": f"Bearer {flow_cookie}"})
    assert response.status_code == 401


def test_a_state_mismatch_or_a_missing_cookie_is_expired(
    client: TestClient, fake: FakeGoogle
) -> None:
    flow_cookie, query = start(client)
    fake.next_id_token = fake.id_token(nonce=query["nonce"])

    mismatch = callback(client, flow_cookie, code="c", state="another-state")
    missing = callback(client, None, code="c", state=query["state"])
    no_state = callback(client, flow_cookie, code="c")

    for response in (mismatch, missing, no_state):
        assert_login_error(response, "expired")
        assert any(h.startswith(FLOW) for h in response.headers.get_list("set-cookie"))
    assert fake.token_requests == []


def test_google_errors_redirect_without_echoing_them(client: TestClient) -> None:
    flow_cookie, query = start(client)
    denied = callback(client, flow_cookie, error="access_denied", state=query["state"])
    other = callback(
        client,
        flow_cookie,
        error="server_error",
        error_description="<script>secret</script>",
        state=query["state"],
    )

    assert_login_error(denied, "cancelled")
    assert_login_error(other, "failed")
    assert "secret" not in other.headers["location"]


def test_a_failed_exchange_or_bad_token_is_failed(client: TestClient, fake: FakeGoogle) -> None:
    flow_cookie, query = start(client)
    fake.token_status = 400
    exchange = callback(client, flow_cookie, code="c", state=query["state"])

    fake.token_status = 200
    flow_cookie, query = start(client)
    fake.next_id_token = fake.id_token(nonce="not-the-flow-nonce")
    wrong_nonce = callback(client, flow_cookie, code="c", state=query["state"])

    flow_cookie, query = start(client)
    fake.next_id_token = fake.id_token(nonce=query["nonce"], aud=ANDROID_CLIENT_ID)
    android_audience = callback(client, flow_cookie, code="c", state=query["state"])

    assert_login_error(exchange, "failed")
    assert_login_error(wrong_nonce, "failed")
    assert_login_error(android_audience, "failed")


def test_an_unverified_google_email_is_reported(client: TestClient, fake: FakeGoogle) -> None:
    response = web_sign_in(client, fake, email=new_email(), email_verified=False)
    assert_login_error(response, "email_not_verified")


def test_start_and_callback_are_rate_limited(client: TestClient) -> None:
    for _ in range(30):
        start(client)
    limited = client.get("/auth/google/start", follow_redirects=False)
    assert_login_error(limited, "rate_limited")
    assert not any(h.startswith(FLOW) for h in limited.headers.get_list("set-cookie"))

    for _ in range(30):
        callback(client, None, state="s")
    assert_login_error(callback(client, None, state="s"), "rate_limited")


# --- not configured -----------------------------------------------------------------------


def test_without_google_configured_everything_says_unavailable(
    migrated_database_url: str, fake: FakeGoogle
) -> None:
    with make_client(_app(migrated_database_url, None), base_url="https://testserver") as off:
        config = off.get("/auth/google")
        started = off.get("/auth/google/start", follow_redirects=False)
        called_back = off.get(
            "/auth/google/callback", params={"code": "c", "state": "s"}, follow_redirects=False
        )
        token = android_sign_in(off, fake.id_token())

    assert config.json() == {"enabled": False, "server_client_id": None}
    assert_login_error(started, "unavailable")
    assert_login_error(called_back, "unavailable")
    assert token.status_code == 503
    assert token.json()["type"].endswith("/google-unavailable")
