"""Account building blocks that need no database: tokens, passwords, limits, client IP (#14)."""

import asyncio
from datetime import UTC, datetime, timedelta
from typing import Any
from uuid import uuid4

import jwt
import pytest
from fastapi import FastAPI, Request
from pydantic import ValidationError
from starlette.datastructures import Headers

from tests.conftest import make_client, make_settings
from watify.accounts.passwords import hash_password, verify_password
from watify.accounts.ratelimit import Limit, RateLimiter, client_ip
from watify.accounts.tokens import (
    DEV_KEYS,
    AccessTokenSigner,
    InvalidAccessToken,
    make_signer,
    token_hash,
)
from watify.api import create_app
from watify.settings import Settings

KEY_A = "a" * 32
KEY_B = "b" * 32


def test_access_token_carries_its_key_id_and_user() -> None:
    signer = AccessTokenSigner(keys={"k1": KEY_A}, active_kid="k1")
    user_id = uuid4()

    token = signer.issue(user_id)

    assert signer.verify(token) == user_id
    assert jwt.get_unverified_header(token)["kid"] == "k1"
    assert jwt.get_unverified_header(token)["alg"] == "HS256"


def test_a_rotated_key_still_verifies_tokens_it_signed() -> None:
    old = AccessTokenSigner(keys={"k1": KEY_A}, active_kid="k1")
    rotated = AccessTokenSigner(keys={"k1": KEY_A, "k2": KEY_B}, active_kid="k2")
    retired = AccessTokenSigner(keys={"k2": KEY_B}, active_kid="k2")
    user_id = uuid4()
    token = old.issue(user_id)

    assert rotated.verify(token) == user_id
    assert rotated.verify(rotated.issue(user_id)) == user_id
    with pytest.raises(InvalidAccessToken):
        retired.verify(token)


def _flip_signature(token: str) -> str:
    head, _, signature = token.rpartition(".")
    return f"{head}.{'A' if signature[0] != 'A' else 'B'}{signature[1:]}"


@pytest.mark.parametrize("mangle", ["signature", "garbage", "empty", "no-kid"])
def test_tampered_tokens_are_refused(mangle: str) -> None:
    signer = AccessTokenSigner(keys={"k1": KEY_A}, active_kid="k1")
    token = signer.issue(uuid4())
    bad = {
        "signature": _flip_signature(token),
        "garbage": "not-a-jwt",
        "empty": "",
        "no-kid": jwt.encode({"sub": str(uuid4())}, KEY_A, algorithm="HS256"),  # pyright: ignore[reportUnknownMemberType]
    }[mangle]

    with pytest.raises(InvalidAccessToken):
        signer.verify(bad)


def test_expired_access_tokens_are_refused() -> None:
    signer = AccessTokenSigner(keys={"k1": KEY_A}, active_kid="k1")
    token = signer.issue(uuid4(), now=datetime.now(UTC) - timedelta(minutes=16))

    with pytest.raises(InvalidAccessToken):
        signer.verify(token)


def test_a_token_signed_with_another_key_under_the_same_kid_is_refused() -> None:
    forged = AccessTokenSigner(keys={"k1": KEY_B}, active_kid="k1").issue(uuid4())

    with pytest.raises(InvalidAccessToken):
        AccessTokenSigner(keys={"k1": KEY_A}, active_kid="k1").verify(forged)


def test_signing_keys_come_from_the_environment(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("JWT_SIGNING_KEYS", f'{{"2026-12":"{KEY_A}","2027-01":"{KEY_B}"}}')
    monkeypatch.setenv("JWT_ACTIVE_KID", "2027-01")

    signer = make_signer(Settings())

    assert signer is not None
    assert signer.active_kid == "2027-01"
    assert set(signer.keys) == {"2026-12", "2027-01"}
    assert KEY_A not in repr(Settings())


@pytest.mark.parametrize(
    ("overrides", "message"),
    [
        ({"jwt_signing_keys": {"k": "short"}}, "shorter than 32 bytes"),
        ({"jwt_signing_keys": {"a": KEY_A, "b": KEY_B}}, "JWT_ACTIVE_KID is required"),
        ({"jwt_signing_keys": {"a": KEY_A}, "jwt_active_kid": "b"}, "names no key"),
        ({"mail_backend": "smtp"}, "needs SMTP_HOST"),
    ],
)
def test_bad_auth_settings_are_refused(overrides: dict[str, Any], message: str) -> None:
    with pytest.raises(ValidationError, match=message):
        make_settings(**overrides)


def test_local_runs_fall_back_to_the_dev_key_but_production_does_not() -> None:
    local = make_signer(make_settings(environment="local"))
    assert local is not None and dict(local.keys) == DEV_KEYS
    assert make_signer(make_settings(environment="production")) is None


def test_without_signing_keys_production_answers_503_for_sign_in() -> None:
    app = create_app(make_settings(environment="production"))
    with make_client(app, raise_server_exceptions=False) as client:
        response = client.post("/auth/login", json={"email": "a@example.com", "password": "x"})

    assert response.status_code == 503
    assert response.headers["content-type"] == "application/problem+json"


def test_passwords_are_argon2id_and_verify() -> None:
    stored = asyncio.run(hash_password("correct horse"))

    assert stored.startswith("$argon2id$")
    assert asyncio.run(verify_password("correct horse", stored))[0] is True
    assert asyncio.run(verify_password("wrong horse", stored))[0] is False
    assert asyncio.run(verify_password("anything", None)) == (False, None)


def test_only_the_hash_of_an_opaque_token_is_kept() -> None:
    assert len(token_hash("abc")) == 32
    assert token_hash("abc") != token_hash("abd")


def test_rate_limiter_counts_per_rule_and_key_within_a_window() -> None:
    now = [1000.0]
    limiter = RateLimiter(clock=lambda: now[0])
    limit = Limit("test", 2, 60)

    assert limiter.hit(limit, "a") is None
    assert limiter.hit(limit, "a") is None
    assert limiter.hit(limit, "a") == pytest.approx(60)
    assert limiter.hit(limit, "b") is None
    assert limiter.hit(Limit("other", 1, 60), "a") is None

    now[0] += 45
    assert limiter.hit(limit, "a") == pytest.approx(15)
    now[0] += 15
    assert limiter.hit(limit, "a") is None


def _request(headers: dict[str, str], peer: str = "10.0.0.1") -> Request:
    return Request(
        {
            "type": "http",
            "headers": Headers(headers).raw,
            "client": (peer, 1234),
            "method": "GET",
            "path": "/",
        }
    )


@pytest.mark.parametrize(
    ("headers", "expected"),
    [
        ({"X-Client-IP": "203.0.113.7", "X-Proxy-Secret": "s" * 40}, "203.0.113.7"),
        ({"X-Client-IP": "2001:db8::1", "X-Proxy-Secret": "s" * 40}, "2001:db8::1"),
        ({"X-Client-IP": "203.0.113.7", "X-Proxy-Secret": "wrong"}, "10.0.0.1"),
        ({"X-Client-IP": "203.0.113.7"}, "10.0.0.1"),
        ({"X-Client-IP": "not-an-ip", "X-Proxy-Secret": "s" * 40}, "10.0.0.1"),
        ({}, "10.0.0.1"),
    ],
)
def test_client_ip_trusts_the_proxy_only_with_the_shared_secret(
    headers: dict[str, str], expected: str
) -> None:
    settings = make_settings(proxy_shared_secret="s" * 40)

    assert client_ip(_request(headers), settings) == expected


def test_without_a_configured_secret_the_forwarded_ip_is_ignored() -> None:
    request = _request({"X-Client-IP": "203.0.113.7", "X-Proxy-Secret": ""})

    assert client_ip(request, make_settings()) == "10.0.0.1"


def test_an_android_request_carrying_the_refresh_cookie_is_refused(app: FastAPI) -> None:
    with make_client(app, raise_server_exceptions=False) as client:
        response = client.post(
            "/auth/refresh",
            headers={"X-Client": "android", "Cookie": "watify_refresh=abc"},
            json={"refresh_token": "abc"},
        )

    assert response.status_code == 400
    assert "refresh_token" not in response.text


def test_empty_auth_variables_mean_unset(monkeypatch: pytest.MonkeyPatch) -> None:
    for name in ("JWT_SIGNING_KEYS", "JWT_ACTIVE_KID", "PROXY_SHARED_SECRET", "SMTP_HOST"):
        monkeypatch.setenv(name, "")

    settings = Settings()

    assert settings.jwt_signing_keys == {}
    assert settings.jwt_active_kid is None
    assert settings.proxy_shared_secret is None  # an empty secret must never match


def test_sign_up_and_verification_limits_come_from_the_settings(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    from watify.accounts import ratelimit

    assert ratelimit.verify_per_ip(Settings()).count == 20
    assert ratelimit.register_per_ip(Settings()).count == 10
    monkeypatch.setenv("VERIFY_PER_IP_PER_HOUR", "1000")
    monkeypatch.setenv("REGISTER_PER_IP_PER_HOUR", "1000")
    raised = Settings()
    assert ratelimit.verify_per_ip(raised) == ratelimit.Limit("verify-ip", 1000, 3600)
    assert ratelimit.register_per_ip(raised).count == 1000
