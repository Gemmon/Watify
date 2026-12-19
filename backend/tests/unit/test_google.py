"""Google sign-in building blocks without a database (#15): ID token checks against a mocked
JWKS, key caching, the code exchange, the web flow cookie and the `next` rules."""

import asyncio
import base64
import hashlib
import json
from collections.abc import Coroutine
from datetime import UTC, datetime, timedelta
from typing import Any
from urllib.parse import parse_qs, urlsplit
from uuid import uuid4

import jwt
import pytest

from tests.conftest import make_client, make_settings
from tests.fake_google import (
    ANDROID_CLIENT_ID,
    OMIT,
    WEB_CLIENT_ID,
    WEB_CLIENT_SECRET,
    WORKSPACE_DOMAIN,
    FakeGoogle,
    public_jwk,
    rsa_key,
)
from watify.accounts import google
from watify.accounts.google import (
    FlowCookieInvalid,
    GoogleClient,
    GoogleEmailNotVerified,
    GoogleIdentity,
    GoogleTokenInvalid,
    GoogleUnavailable,
    google_is_authoritative,
)
from watify.accounts.tokens import AccessTokenSigner, InvalidAccessToken
from watify.api import create_app

KEY_A = "a" * 32
KEY_B = "b" * 32


def run[T](coroutine: Coroutine[Any, Any, T]) -> T:
    return asyncio.run(coroutine)


def verify(
    client: GoogleClient, token: str, *, android: bool = False, nonce: str | None = None
) -> GoogleIdentity:
    audiences = client.android_audiences if android else client.web_audiences
    return run(client.verify_id_token(token, audiences=audiences, nonce=nonce))


# --- ID tokens --------------------------------------------------------------------------


def test_a_valid_token_for_the_web_client_gives_the_identity() -> None:
    fake = FakeGoogle()
    identity = verify(fake.client(), fake.id_token(nonce="n-1"), nonce="n-1")

    assert identity.subject == "108000000000000000001"
    assert identity.email == "someone@gmail.com"
    assert identity.name == "Some One"


@pytest.mark.parametrize(
    ("aud", "azp"),
    [
        (WEB_CLIENT_ID, ANDROID_CLIENT_ID),  # Credential Manager with the web server client id
        (WEB_CLIENT_ID, OMIT),
        (ANDROID_CLIENT_ID, ANDROID_CLIENT_ID),
        ([WEB_CLIENT_ID, "someone-else"], ANDROID_CLIENT_ID),
    ],
)
def test_android_accepts_tokens_for_the_web_or_the_android_client(aud: Any, azp: Any) -> None:
    fake = FakeGoogle()
    identity = verify(fake.client(), fake.id_token(aud=aud, azp=azp), android=True)
    assert identity.email == "someone@gmail.com"


def test_the_web_flow_refuses_a_token_for_the_android_client() -> None:
    fake = FakeGoogle()
    with pytest.raises(GoogleTokenInvalid):
        verify(fake.client(), fake.id_token(aud=ANDROID_CLIENT_ID))


def test_the_issuer_may_be_spelt_without_the_scheme() -> None:
    fake = FakeGoogle()
    assert verify(fake.client(), fake.id_token(iss="accounts.google.com")).subject


def test_email_verified_may_be_the_string_true() -> None:
    fake = FakeGoogle()
    assert verify(fake.client(), fake.id_token(email_verified="true")).subject


def test_a_consumer_token_has_no_hosted_domain() -> None:
    fake = FakeGoogle()
    assert verify(fake.client(), fake.id_token()).hosted_domain is None


def test_a_workspace_token_gives_its_hosted_domain() -> None:
    fake = FakeGoogle()
    token = fake.id_token(email=f"ada@{WORKSPACE_DOMAIN}", hd=WORKSPACE_DOMAIN)
    assert verify(fake.client(), token).hosted_domain == WORKSPACE_DOMAIN


@pytest.mark.parametrize("hd", ["", 42, None])
def test_a_hosted_domain_that_is_not_a_name_counts_as_none(hd: Any) -> None:
    fake = FakeGoogle()
    assert verify(fake.client(), fake.id_token(hd=hd)).hosted_domain is None


# --- D-101: whether Google speaks for the email -------------------------------------------


@pytest.mark.parametrize(
    ("email", "hosted_domain", "expected"),
    [
        ("ada@gmail.com", None, True),
        ("ada@googlemail.com", None, True),
        ("Ada@GMAIL.COM", None, True),
        ("ada@GoogleMail.Com", None, True),
        ("  ada@gmail.com  ", None, True),
        # A Gmail address is fine whatever `hd` says.
        ("ada@gmail.com", "workspace.example", True),
        ("ada@workspace.example", "workspace.example", True),
        ("ada@Workspace.Example", "WORKSPACE.example", True),
        ("ada@workspace.example", "other.example", False),
        ("ada@sub.workspace.example", "workspace.example", False),
        ("ada@workspace.example", None, False),
        ("ada@workspace.example", "", False),
        ("ada@example.com", None, False),
        ("ada@gmail.com.evil.example", None, False),
        ("ada@notgmail.com", None, False),
        ("ada@gmail.com.", None, False),
        ("ada@", None, False),
        ("ada@", "", False),
        ("@gmail.com", None, False),
        ("gmail.com", None, False),
        ("", None, False),
    ],
)
def test_google_is_authoritative_only_for_mailboxes_it_runs(
    email: str, hosted_domain: str | None, expected: bool
) -> None:
    assert google_is_authoritative(email, hosted_domain) is expected


def _unsigned(fake: FakeGoogle) -> str:
    def part(value: dict[str, Any]) -> str:
        return base64.urlsafe_b64encode(json.dumps(value).encode()).rstrip(b"=").decode()

    claims = jwt.decode(  # pyright: ignore[reportUnknownMemberType]
        fake.id_token(), options={"verify_signature": False}
    )
    return f"{part({'alg': 'none', 'kid': fake.kid})}.{part(claims)}."


def _wrong_alg(fake: FakeGoogle, algorithm: str) -> str:
    if algorithm.startswith("HS"):
        return fake.id_token(key="h" * 64, algorithm=algorithm)  # pyright: ignore[reportArgumentType]
    return fake.id_token(algorithm=algorithm)


@pytest.mark.parametrize(
    "case",
    [
        "wrong audience",
        "expired",
        "issued in the future",
        "wrong issuer",
        "bad signature",
        "unknown kid",
        "alg none",
        "alg HS256",
        "alg RS512",
        "no sub",
        "no email",
        "no exp",
        "no iat",
        "garbage",
        "empty",
        "too long",
    ],
)
def test_bad_tokens_are_refused(case: str) -> None:
    fake = FakeGoogle()
    now = int(datetime.now(UTC).timestamp())
    token = {
        "wrong audience": lambda: fake.id_token(aud="another-app.apps.googleusercontent.com"),
        "expired": lambda: fake.id_token(iat=now - 7200, exp=now - 3600),
        "issued in the future": lambda: fake.id_token(iat=now + 3600, exp=now + 7200),
        "wrong issuer": lambda: fake.id_token(iss="https://evil.example.com"),
        "bad signature": lambda: fake.id_token(key=rsa_key("attacker")),
        "unknown kid": lambda: fake.id_token(kid="not-a-google-key"),
        "alg none": lambda: _unsigned(fake),
        "alg HS256": lambda: _wrong_alg(fake, "HS256"),
        "alg RS512": lambda: _wrong_alg(fake, "RS512"),
        "no sub": lambda: fake.id_token(sub=OMIT),
        "no email": lambda: fake.id_token(email=OMIT),
        "no exp": lambda: fake.id_token(exp=OMIT),
        "no iat": lambda: fake.id_token(iat=OMIT),
        "garbage": lambda: "not.a.token",
        "empty": lambda: "",
        "too long": lambda: fake.id_token(padding="x" * 5000),
    }[case]()
    with pytest.raises(GoogleTokenInvalid):
        verify(fake.client(), token, android=True)


@pytest.mark.parametrize("value", [False, "false", OMIT, 1])
def test_an_unverified_email_is_refused(value: Any) -> None:
    fake = FakeGoogle()
    with pytest.raises(GoogleEmailNotVerified):
        verify(fake.client(), fake.id_token(email_verified=value), android=True)


@pytest.mark.parametrize("sent", ["another-nonce", OMIT])
def test_the_web_flow_needs_its_own_nonce(sent: Any) -> None:
    fake = FakeGoogle()
    with pytest.raises(GoogleTokenInvalid):
        verify(fake.client(), fake.id_token(nonce=sent), nonce="the-nonce")


# --- keys -------------------------------------------------------------------------------


class Clock:
    def __init__(self) -> None:
        self.now = 1000.0

    def __call__(self) -> float:
        return self.now


def test_keys_are_kept_for_max_age_then_fetched_again() -> None:
    fake, clock = FakeGoogle(), Clock()
    fake.cache_control = "public, max-age=120"
    client = fake.client(clock=clock)

    verify(client, fake.id_token())
    verify(client, fake.id_token())
    assert fake.jwks_fetches == 1
    clock.now += 121
    verify(client, fake.id_token())
    assert fake.jwks_fetches == 2


def test_an_unknown_kid_refetches_at_most_once_a_minute() -> None:
    fake, clock = FakeGoogle(), Clock()
    client = fake.client(clock=clock)
    verify(client, fake.id_token())
    rotated = rsa_key("rotated")

    for _ in range(3):
        with pytest.raises(GoogleTokenInvalid):
            verify(client, fake.id_token(key=rotated, kid="new-key"))
    assert fake.jwks_fetches == 1  # the first fetch was less than a minute ago

    clock.now += 61
    fake.jwks["keys"].append(public_jwk(rotated, "new-key"))
    assert verify(client, fake.id_token(key=rotated, kid="new-key")).subject
    assert fake.jwks_fetches == 2


def test_keys_google_cannot_serve_make_the_check_unavailable() -> None:
    fake = FakeGoogle()
    fake.jwks_status = 500
    with pytest.raises(GoogleUnavailable):
        verify(fake.client(), fake.id_token())


def test_kept_keys_still_work_when_a_refresh_fails() -> None:
    fake, clock = FakeGoogle(), Clock()
    client = fake.client(clock=clock)
    verify(client, fake.id_token())
    clock.now += 7200
    fake.jwks_status = 503

    assert verify(client, fake.id_token()).subject
    assert fake.jwks_fetches == 2


@pytest.mark.parametrize(
    ("header", "seconds"),
    [
        ("public, max-age=19213, must-revalidate, no-transform", 19213.0),
        ("max-age=60", 60.0),
        ("no-cache", 3600.0),
        (None, 3600.0),
        ("max-age=99999999", 86400.0),
    ],
)
def test_keys_lifetime_follows_max_age(header: str | None, seconds: float) -> None:
    assert google.keys_lifetime(header) == seconds


# --- code exchange ----------------------------------------------------------------------


def test_the_code_exchange_sends_the_verifier_and_secret() -> None:
    fake = FakeGoogle()
    fake.next_id_token = "the-id-token"

    token = run(
        fake.client().exchange_code(
            "the-code", redirect_uri="https://w.test/api/auth/google/callback", code_verifier="v"
        )
    )

    assert token == "the-id-token"
    assert fake.token_requests == [
        {
            "code": "the-code",
            "client_id": WEB_CLIENT_ID,
            "client_secret": WEB_CLIENT_SECRET,
            "redirect_uri": "https://w.test/api/auth/google/callback",
            "grant_type": "authorization_code",
            "code_verifier": "v",
        }
    ]


@pytest.mark.parametrize("status", [400, 500])
def test_a_failed_exchange_is_unavailable(status: int) -> None:
    fake = FakeGoogle()
    fake.token_status = status
    with pytest.raises(GoogleUnavailable):
        run(fake.client().exchange_code("c", redirect_uri="r", code_verifier="v"))


def test_an_answer_without_an_id_token_is_unavailable() -> None:
    fake = FakeGoogle()
    fake.next_id_token = None
    with pytest.raises(GoogleUnavailable):
        run(fake.client().exchange_code("c", redirect_uri="r", code_verifier="v"))


# --- the web flow -----------------------------------------------------------------------


def test_the_authorize_url_asks_for_a_code_with_pkce() -> None:
    flow = google.new_flow("/")
    url = urlsplit(FakeGoogle().client().authorize_url(redirect_uri="https://w.test/cb", flow=flow))
    query = {k: v[0] for k, v in parse_qs(url.query).items()}

    assert f"{url.scheme}://{url.netloc}{url.path}" == google.AUTHORIZE_URL
    assert query == {
        "response_type": "code",
        "client_id": WEB_CLIENT_ID,
        "redirect_uri": "https://w.test/cb",
        "scope": "openid email profile",
        "state": flow.state,
        "nonce": flow.nonce,
        "code_challenge": base64.urlsafe_b64encode(
            hashlib.sha256(flow.code_verifier.encode()).digest()
        )
        .rstrip(b"=")
        .decode(),
        "code_challenge_method": "S256",
        "prompt": "select_account",
    }
    assert 43 <= len(flow.code_verifier) <= 128


def test_the_flow_cookie_round_trips_and_checks_the_state() -> None:
    signer = AccessTokenSigner(keys={"k1": KEY_A}, active_kid="k1")
    flow = google.new_flow("/tracks?x=1")
    cookie = google.sign_flow(signer, flow)

    assert google.read_flow(signer, cookie, flow.state) == flow
    with pytest.raises(FlowCookieInvalid):
        google.read_flow(signer, cookie, "another-state")
    with pytest.raises(FlowCookieInvalid):
        google.read_flow(signer, None, flow.state)
    with pytest.raises(FlowCookieInvalid):
        google.read_flow(signer, cookie, None)


def test_the_flow_cookie_expires_after_ten_minutes() -> None:
    signer = AccessTokenSigner(keys={"k1": KEY_A}, active_kid="k1")
    flow = google.new_flow("/")
    cookie = google.sign_flow(signer, flow, now=datetime.now(UTC) - timedelta(minutes=11))
    with pytest.raises(FlowCookieInvalid):
        google.read_flow(signer, cookie, flow.state)


def test_a_tampered_or_foreign_flow_cookie_is_refused() -> None:
    signer = AccessTokenSigner(keys={"k1": KEY_A}, active_kid="k1")
    other = AccessTokenSigner(keys={"k1": KEY_B}, active_kid="k1")
    flow = google.new_flow("/")
    cookie = google.sign_flow(signer, flow)
    head, payload, signature = cookie.split(".")

    with pytest.raises(FlowCookieInvalid):
        google.read_flow(other, cookie, flow.state)
    with pytest.raises(FlowCookieInvalid):
        google.read_flow(signer, f"{head}.{payload}.{signature[::-1]}", flow.state)


def test_flow_cookies_and_access_tokens_never_pass_for_each_other() -> None:
    signer = AccessTokenSigner(keys={"k1": KEY_A}, active_kid="k1")
    flow = google.new_flow("/")

    with pytest.raises(InvalidAccessToken):
        signer.verify(google.sign_flow(signer, flow))
    with pytest.raises(FlowCookieInvalid):
        google.read_flow(signer, signer.issue(uuid4()), flow.state)


@pytest.mark.parametrize(
    ("value", "expected"),
    [
        ("/tracks/1?tab=comments#top", "/tracks/1?tab=comments#top"),
        ("/", "/"),
        (None, "/"),
        ("", "/"),
        ("//evil.example.com/x", "/"),
        ("/\\evil.example.com", "/"),
        ("https://evil.example.com/", "/"),
        ("javascript:alert(1)", "/"),
        ("tracks", "/"),
        ("/a\r\nSet-Cookie: x=1", "/"),
        ("/" + "a" * 600, "/"),
    ],
)
def test_next_is_kept_only_when_it_is_a_path_on_this_site(value: str | None, expected: str) -> None:
    assert google.safe_next(value) == expected


def test_with_query_adds_or_replaces_a_parameter() -> None:
    assert google.with_query("/", google="signed-in") == "/?google=signed-in"
    assert (
        google.with_query("/t?a=1&google=old#c", google="new-account")
        == "/t?a=1&google=new-account#c"
    )


# --- configuration ----------------------------------------------------------------------


def test_google_is_off_without_the_web_client_id_and_secret() -> None:
    assert google.make_google(make_settings()) is None
    assert google.make_google(make_settings(google_web_client_id=WEB_CLIENT_ID)) is None
    assert (
        google.make_google(make_settings(google_web_client_id="", google_web_client_secret=""))
        is None
    )
    client = google.make_google(
        make_settings(google_web_client_id=WEB_CLIENT_ID, google_web_client_secret="s")
    )
    assert client is not None and client.android_audiences == (WEB_CLIENT_ID,)


def test_the_config_endpoint_says_whether_google_is_on() -> None:
    off = make_client(create_app(make_settings())).get("/auth/google")
    on = make_client(
        create_app(
            make_settings(
                google_web_client_id=WEB_CLIENT_ID,
                google_web_client_secret="s",
                google_android_client_id=ANDROID_CLIENT_ID,
            )
        )
    ).get("/auth/google")

    assert off.json() == {"enabled": False, "server_client_id": None}
    assert on.json() == {"enabled": True, "server_client_id": WEB_CLIENT_ID}
    assert on.headers["cache-control"] == "public, max-age=300"
