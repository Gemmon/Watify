"""A stand-in for Google's keys and token endpoints (#15): no test reaches the network.

`FakeGoogle` holds an RSA key made for the test run, serves its public half as Google's JWK
set and answers the code exchange with whatever ID token the test put in `next_id_token`,
all through an `httpx2.MockTransport` given to `GoogleClient`.
"""

import json
import time
from functools import cache
from typing import Any
from urllib.parse import parse_qs

import httpx2 as httpx
import jwt
from cryptography.hazmat.primitives.asymmetric import rsa
from jwt.algorithms import RSAAlgorithm

from watify.accounts.google import CERTS_URL, TOKEN_URL, GoogleClient

WEB_CLIENT_ID = "web-client.apps.googleusercontent.com"
ANDROID_CLIENT_ID = "android-client.apps.googleusercontent.com"
WEB_CLIENT_SECRET = "fake"
KID = "test-key-1"
# A Google Workspace domain: tokens for its accounts carry `hd` (D-101).
WORKSPACE_DOMAIN = "workspace.example.com"
# A claim set to this is left out of the token.
OMIT: Any = object()


@cache
def rsa_key(name: str = "google") -> rsa.RSAPrivateKey:
    """One 2048-bit key per name for the whole run (making one takes a moment)."""
    del name
    return rsa.generate_private_key(public_exponent=65537, key_size=2048)


def public_jwk(key: rsa.RSAPrivateKey, kid: str) -> dict[str, Any]:
    jwk: dict[str, Any] = json.loads(RSAAlgorithm.to_jwk(key.public_key()))
    jwk.update(kid=kid, alg="RS256", use="sig")
    return jwk


class FakeGoogle:
    def __init__(self) -> None:
        self.key = rsa_key()
        self.kid = KID
        self.jwks: dict[str, Any] = {"keys": [public_jwk(self.key, self.kid)]}
        self.cache_control = "public, max-age=3600, must-revalidate"
        self.jwks_status = 200
        self.jwks_fetches = 0
        self.next_id_token: str | None = None
        self.token_status = 200
        self.token_requests: list[dict[str, str]] = []

    def handler(self, request: httpx.Request) -> httpx.Response:
        url = str(request.url)
        if request.method == "GET" and url == CERTS_URL:
            self.jwks_fetches += 1
            return httpx.Response(
                self.jwks_status, json=self.jwks, headers={"Cache-Control": self.cache_control}
            )
        if request.method == "POST" and url == TOKEN_URL:
            form = {k: v[0] for k, v in parse_qs(request.content.decode()).items()}
            self.token_requests.append(form)
            if self.token_status != 200:
                return httpx.Response(self.token_status, json={"error": "invalid_grant"})
            return httpx.Response(
                200,
                json={
                    "access_token": "fake",
                    "expires_in": 3599,
                    "id_token": self.next_id_token,
                    "scope": "openid email profile",
                    "token_type": "Bearer",
                },
            )
        return httpx.Response(404)

    def client(self, *, android: bool = True, clock: Any = None) -> GoogleClient:
        extra: dict[str, Any] = {"clock": clock} if clock is not None else {}
        return GoogleClient(
            web_client_id=WEB_CLIENT_ID,
            web_client_secret=WEB_CLIENT_SECRET,
            android_client_id=ANDROID_CLIENT_ID if android else None,
            transport=httpx.MockTransport(self.handler),
            **extra,
        )

    def id_token(
        self,
        *,
        key: rsa.RSAPrivateKey | None = None,
        kid: str | None = None,
        algorithm: str = "RS256",
        hd: str | None = None,
        **claims: Any,
    ) -> str:
        """A Google-shaped ID token; pass a claim to change it, `OMIT` to leave it out.

        A consumer account's token has no `hd`; pass `hd` for a Workspace account's (D-101).
        """
        now = int(time.time())
        values: dict[str, Any] = {
            "iss": "https://accounts.google.com",
            "azp": WEB_CLIENT_ID,
            "aud": WEB_CLIENT_ID,
            "sub": "108000000000000000001",
            "email": "someone@gmail.com",
            "email_verified": True,
            "name": "Some One",
            "iat": now,
            "exp": now + 3600,
        }
        if hd is not None:
            values["hd"] = hd
        values.update(claims)
        payload = {k: v for k, v in values.items() if v is not OMIT}
        return jwt.encode(  # pyright: ignore[reportUnknownMemberType]
            payload,
            key or self.key,
            algorithm=algorithm,
            headers={"kid": kid or self.kid},
        )
