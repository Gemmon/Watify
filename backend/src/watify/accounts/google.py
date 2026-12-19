"""Google sign-in (#15, D-010): ID token checks, the code exchange and the web flow cookie.

No Google SDK: PyJWT verifies the RS256 ID tokens against Google's published keys (JWKS),
which are fetched with httpx2 and kept for as long as Google's `Cache-Control: max-age`
says. A token whose `kid` is not among the kept keys makes one fresh fetch, at most once a
minute, so a key Google has just rotated in is found and garbage `kid`s cannot hammer Google.

- The web flow (authorization code with PKCE) checks the token for the web client id and the
  nonce it sent; the Android app's Credential Manager token may carry either client id.
- Google must report the email as verified; the account rules live in
  `watify.accounts.service.google_sign_in`.
- `email_verified` only says the address was confirmed once, when the Google account was
  made; Google speaks for it today only when it runs the mailbox (D-101): a Gmail address, or
  a Workspace one whose `hd` claim names the email's domain (`google_is_authoritative`).
- The web flow keeps state, nonce, PKCE verifier and the page to return to in a short-lived
  cookie, an HS256 JWT signed with a key derived from the access token key, with its own
  issuer, audience and type, so it can never pass as an access token (or the other way).

The HTTP transport is injectable: tests serve a JWKS and the token endpoint from an
`httpx2.MockTransport` and never reach the network.
"""

import asyncio
import base64
import hashlib
import hmac
import re
import secrets
import time
from collections.abc import Callable, Mapping
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Any, Final, cast
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit

import httpx2 as httpx
import jwt
import structlog

from watify.accounts.tokens import AccessTokenSigner
from watify.settings import Settings

logger = structlog.stdlib.get_logger("watify.accounts")

CERTS_URL: Final = "https://www.googleapis.com/oauth2/v3/certs"
AUTHORIZE_URL: Final = "https://accounts.google.com/o/oauth2/v2/auth"
TOKEN_URL: Final = "https://oauth2.googleapis.com/token"
# Google's ID tokens use either spelling (OpenID Connect, "Validating an ID token").
ISSUERS: Final = ("https://accounts.google.com", "accounts.google.com")
ALGORITHM: Final = "RS256"
SCOPE: Final = "openid email profile"
# Clocks drift; Google's own libraries allow a few seconds, the brief allows up to a minute.
LEEWAY_SECONDS: Final = 30
HTTP_TIMEOUT_SECONDS: Final = 5.0
# Used when Google's answer has no usable max-age; Google rotates keys over days.
DEFAULT_KEYS_SECONDS: Final = 3600.0
MAX_KEYS_SECONDS: Final = 24 * 3600.0
# An unknown `kid` refetches the keys at most this often.
REFETCH_SECONDS: Final = 60.0
# Domains whose mailboxes Google itself runs (D-101).
GMAIL_DOMAINS: Final = frozenset({"gmail.com", "googlemail.com"})
# Google ID tokens are about 1 KB; the request model allows 4096 characters.
MAX_ID_TOKEN_LENGTH: Final = 4096

FLOW_COOKIE: Final = "watify_google"
FLOW_COOKIE_PATH: Final = "/api/auth/google"
FLOW_TTL: Final = timedelta(minutes=10)
FLOW_ISSUER: Final = "watify-google-flow"
FLOW_AUDIENCE: Final = "watify-google-callback"
FLOW_TYPE: Final = "watify-google-flow+jwt"
FLOW_ALGORITHM: Final = "HS256"
_FLOW_KEY_LABEL: Final = b"watify google flow"
# The page to return to is kept in the cookie, so it stays short.
MAX_NEXT_LENGTH: Final = 512

_MAX_AGE = re.compile(r"(?:^|,)\s*max-age\s*=\s*(\d+)\s*(?:,|$)", re.IGNORECASE)


class GoogleTokenInvalid(Exception):
    """The ID token is malformed, expired, for another client, or not signed by Google."""


class GoogleEmailNotVerified(Exception):
    """The ID token is valid, but Google does not vouch for the email address."""


class GoogleUnavailable(Exception):
    """Google could not be reached, or answered something unusable."""


class FlowCookieInvalid(Exception):
    """The web flow cookie is missing, expired, tampered with, or does not match."""


@dataclass(frozen=True)
class GoogleIdentity:
    """What a verified Google ID token says about its user."""

    subject: str
    email: str
    name: str | None
    # The `hd` claim: the Workspace domain of the Google account, None for consumer accounts.
    hosted_domain: str | None = None


@dataclass(frozen=True)
class FlowState:
    """What the web flow keeps between `start` and `callback`."""

    state: str
    nonce: str
    code_verifier: str
    next_path: str


def google_is_authoritative(email: str, hosted_domain: str | None) -> bool:
    """Whether Google speaks for `email` today, not just when the account was made (D-101).

    True for a Gmail address (`gmail.com`, `googlemail.com`), or when the token's `hd` claim
    (the Workspace domain) equals the email's domain; both compared without case. Any other
    address may belong to someone who no longer controls it: an ex-employee, an expired domain.
    """
    local, at, domain = email.strip().rpartition("@")
    domain = domain.strip().lower()
    if not at or not local or not domain:
        return False
    if domain in GMAIL_DOMAINS:
        return True
    return hosted_domain is not None and hosted_domain.strip().lower() == domain


def _clock() -> float:
    return time.monotonic()


def keys_lifetime(cache_control: str | None) -> float:
    """Seconds to keep Google's keys: `max-age` from Cache-Control, else an hour."""
    if cache_control:
        match = _MAX_AGE.search(cache_control)
        if match is not None:
            return min(float(match.group(1)), MAX_KEYS_SECONDS)
    return DEFAULT_KEYS_SECONDS


class GoogleClient:
    """Talks to Google for one API process: keeps its keys, verifies tokens, swaps codes."""

    def __init__(
        self,
        *,
        web_client_id: str,
        web_client_secret: str,
        android_client_id: str | None = None,
        transport: httpx.AsyncBaseTransport | None = None,
        clock: Callable[[], float] = _clock,
    ) -> None:
        self.web_client_id = web_client_id
        self._web_client_secret = web_client_secret
        self.android_client_id = android_client_id
        self._transport = transport
        self._clock = clock
        self._keys: dict[str, jwt.PyJWK] = {}
        self._keys_expire_at = float("-inf")
        self._fetched_at = float("-inf")
        self._lock = asyncio.Lock()

    @property
    def web_audiences(self) -> tuple[str, ...]:
        return (self.web_client_id,)

    @property
    def android_audiences(self) -> tuple[str, ...]:
        """The web client id (Credential Manager's server client id) and the Android one."""
        if self.android_client_id:
            return (self.web_client_id, self.android_client_id)
        return (self.web_client_id,)

    def _client(self) -> httpx.AsyncClient:
        return httpx.AsyncClient(timeout=HTTP_TIMEOUT_SECONDS, transport=self._transport)

    # --- keys --------------------------------------------------------------------------

    async def _fetch_keys(self) -> None:
        """Replace the kept keys with Google's current set; the caller holds the lock."""
        self._fetched_at = self._clock()
        try:
            async with self._client() as client:
                response = await client.get(CERTS_URL)
            response.raise_for_status()
            document: object = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise GoogleUnavailable(f"keys not fetched: {type(exc).__name__}") from exc
        keys = _parse_jwks(document)
        if not keys:
            raise GoogleUnavailable("keys not fetched: no usable RSA key")
        self._keys = keys
        self._keys_expire_at = self._clock() + keys_lifetime(response.headers.get("cache-control"))

    async def key_for(self, kid: str) -> jwt.PyJWK:
        """Google's key with this id; raises GoogleTokenInvalid for an id Google does not use."""
        async with self._lock:
            now = self._clock()
            if now >= self._keys_expire_at:
                try:
                    await self._fetch_keys()
                except GoogleUnavailable:
                    if not self._keys:
                        raise
                    # Keys Google published recently are still the best we have.
                    logger.warning("google keys not refreshed; using the kept ones")
            elif kid not in self._keys and now - self._fetched_at >= REFETCH_SECONDS:
                await self._fetch_keys()
            key = self._keys.get(kid)
        if key is None:
            raise GoogleTokenInvalid("unknown key id")
        return key

    # --- tokens ------------------------------------------------------------------------

    async def verify_id_token(
        self, token: str, *, audiences: tuple[str, ...], nonce: str | None = None
    ) -> GoogleIdentity:
        """Check an ID token; with `nonce`, it must carry exactly that nonce."""
        if not token or len(token) > MAX_ID_TOKEN_LENGTH:
            raise GoogleTokenInvalid("wrong length")
        try:
            header = jwt.get_unverified_header(token)
        except (jwt.PyJWTError, ValueError, TypeError) as exc:
            raise GoogleTokenInvalid("malformed header") from exc
        kid = header.get("kid")
        if header.get("alg") != ALGORITHM or not isinstance(kid, str) or not kid:
            raise GoogleTokenInvalid("wrong algorithm or no key id")
        key = await self.key_for(kid)
        try:
            claims: dict[str, Any] = jwt.decode(  # pyright: ignore[reportUnknownMemberType]
                token,
                key,
                algorithms=[ALGORITHM],
                audience=list(audiences),
                issuer=ISSUERS,
                leeway=LEEWAY_SECONDS,
                options={"require": ["exp", "iat", "iss", "aud", "sub"]},
            )
        except (jwt.PyJWTError, ValueError, TypeError) as exc:
            raise GoogleTokenInvalid(type(exc).__name__) from exc
        subject = claims.get("sub")
        email = claims.get("email")
        if not isinstance(subject, str) or not subject or len(subject) > 255:
            raise GoogleTokenInvalid("no subject")
        if not isinstance(email, str) or "@" not in email or len(email) > 320:
            raise GoogleTokenInvalid("no email")
        if nonce is not None:
            sent = claims.get("nonce")
            if not isinstance(sent, str) or not hmac.compare_digest(sent.encode(), nonce.encode()):
                raise GoogleTokenInvalid("wrong nonce")
        verified = claims.get("email_verified")
        if verified is not True and verified != "true":
            raise GoogleEmailNotVerified
        name = claims.get("name")
        hd = claims.get("hd")
        return GoogleIdentity(
            subject=subject,
            email=email.strip(),
            name=name if isinstance(name, str) else None,
            hosted_domain=hd if isinstance(hd, str) and hd else None,
        )

    async def exchange_code(self, code: str, *, redirect_uri: str, code_verifier: str) -> str:
        """Swap an authorization code for its ID token (not yet verified)."""
        try:
            async with self._client() as client:
                response = await client.post(
                    TOKEN_URL,
                    data={
                        "code": code,
                        "client_id": self.web_client_id,
                        "client_secret": self._web_client_secret,
                        "redirect_uri": redirect_uri,
                        "grant_type": "authorization_code",
                        "code_verifier": code_verifier,
                    },
                    headers={"Accept": "application/json"},
                )
            if response.status_code != 200:
                # Google's error code only; its description may echo request values.
                raise GoogleUnavailable(f"token endpoint answered {response.status_code}")
            body: object = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise GoogleUnavailable(f"code not exchanged: {type(exc).__name__}") from exc
        id_token = cast(dict[str, object], body).get("id_token") if isinstance(body, dict) else None
        if not isinstance(id_token, str) or not id_token:
            raise GoogleUnavailable("no id_token in the answer")
        return id_token

    def authorize_url(self, *, redirect_uri: str, flow: FlowState) -> str:
        """Google's consent page for this flow (authorization code with PKCE S256)."""
        query = urlencode(
            {
                "response_type": "code",
                "client_id": self.web_client_id,
                "redirect_uri": redirect_uri,
                "scope": SCOPE,
                "state": flow.state,
                "nonce": flow.nonce,
                "code_challenge": code_challenge(flow.code_verifier),
                "code_challenge_method": "S256",
                "prompt": "select_account",
            }
        )
        return f"{AUTHORIZE_URL}?{query}"


def _parse_jwks(document: object) -> dict[str, jwt.PyJWK]:
    """The RS256-capable keys of a JWK set, by key id; anything else is skipped."""
    if not isinstance(document, dict):
        return {}
    entries = cast(dict[str, object], document).get("keys")
    if not isinstance(entries, list):
        return {}
    keys: dict[str, jwt.PyJWK] = {}
    for entry in cast(list[object], entries):
        if not isinstance(entry, dict):
            continue
        data = cast(dict[str, Any], entry)
        kid = data.get("kid")
        if data.get("kty") != "RSA" or data.get("alg", ALGORITHM) != ALGORITHM:
            continue
        if not isinstance(kid, str) or not kid:
            continue
        try:
            keys[kid] = jwt.PyJWK(data, algorithm=ALGORITHM)
        except jwt.PyJWTError, ValueError, TypeError:
            continue
    return keys


def make_google(settings: Settings) -> GoogleClient | None:
    """The client for these settings, or None when Google sign-in is not configured."""
    if settings.google_web_client_id is None or settings.google_web_client_secret is None:
        return None
    return GoogleClient(
        web_client_id=settings.google_web_client_id,
        web_client_secret=settings.google_web_client_secret.get_secret_value(),
        android_client_id=settings.google_android_client_id,
    )


def redirect_uri(settings: Settings) -> str:
    """Where Google sends the browser back: the Pages proxy path of the callback (D-023)."""
    return f"{settings.public_web_url}/api/auth/google/callback"


# --- the web flow -------------------------------------------------------------------------


def code_challenge(verifier: str) -> str:
    """PKCE S256: base64url(SHA-256(verifier)) without padding (RFC 7636 § 4.2)."""
    digest = hashlib.sha256(verifier.encode("ascii")).digest()
    return base64.urlsafe_b64encode(digest).rstrip(b"=").decode("ascii")


def safe_next(value: str | None) -> str:
    """`value` if it is a path on this site, else `/` (no open redirect)."""
    if (
        not value
        or len(value) > MAX_NEXT_LENGTH
        or not value.startswith("/")
        or value.startswith("//")
        or "\\" in value
        or any(ord(char) < 0x20 or ord(char) == 0x7F for char in value)
    ):
        return "/"
    parts = urlsplit(value)
    if parts.scheme or parts.netloc:
        return "/"
    return value


def with_query(path: str, **params: str) -> str:
    """`path` with these query parameters set (replacing any of the same name)."""
    parts = urlsplit(path)
    query = [(k, v) for k, v in parse_qsl(parts.query, keep_blank_values=True) if k not in params]
    query.extend(params.items())
    return urlunsplit(("", "", parts.path, urlencode(query), parts.fragment))


def new_flow(next_path: str) -> FlowState:
    return FlowState(
        state=secrets.token_urlsafe(32),
        nonce=secrets.token_urlsafe(32),
        # 64 random bytes: 86 characters, inside PKCE's 43 to 128.
        code_verifier=secrets.token_urlsafe(64),
        next_path=next_path,
    )


def _flow_key(signer: AccessTokenSigner, kid: str) -> bytes | None:
    """A key for the flow cookie, derived from an access token key: never that key itself."""
    secret = signer.keys.get(kid)
    if secret is None:
        return None
    return hmac.new(secret.encode(), _FLOW_KEY_LABEL, hashlib.sha256).digest()


def sign_flow(signer: AccessTokenSigner, flow: FlowState, *, now: datetime | None = None) -> str:
    issued = now or datetime.now(UTC)
    key = _flow_key(signer, signer.active_kid)
    if key is None:
        raise ValueError("the active key id names no key")
    return jwt.encode(  # pyright: ignore[reportUnknownMemberType]
        {
            "iss": FLOW_ISSUER,
            "aud": FLOW_AUDIENCE,
            "iat": int(issued.timestamp()),
            "exp": int((issued + FLOW_TTL).timestamp()),
            "state": flow.state,
            "nonce": flow.nonce,
            "verifier": flow.code_verifier,
            "next": flow.next_path,
        },
        key,
        algorithm=FLOW_ALGORITHM,
        headers={"kid": signer.active_kid, "typ": FLOW_TYPE},
    )


def read_flow(signer: AccessTokenSigner, cookie: str | None, state: str | None) -> FlowState:
    """The flow in a valid cookie whose state equals `state`; raises FlowCookieInvalid."""
    if not cookie or not state:
        raise FlowCookieInvalid("missing")
    try:
        header = jwt.get_unverified_header(cookie)
        kid = header.get("kid")
        key = _flow_key(signer, kid) if isinstance(kid, str) else None
        if key is None or header.get("typ") != FLOW_TYPE:
            raise FlowCookieInvalid("unknown key or type")
        claims: Mapping[str, Any] = jwt.decode(  # pyright: ignore[reportUnknownMemberType]
            cookie,
            key,
            algorithms=[FLOW_ALGORITHM],
            audience=FLOW_AUDIENCE,
            issuer=FLOW_ISSUER,
            options={"require": ["exp", "iat", "iss", "aud"]},
        )
    except (jwt.PyJWTError, ValueError, TypeError) as exc:
        raise FlowCookieInvalid(type(exc).__name__) from exc
    values = [claims.get(name) for name in ("state", "nonce", "verifier", "next")]
    if not all(isinstance(value, str) and value for value in values):
        raise FlowCookieInvalid("incomplete")
    kept_state, nonce, verifier, next_path = (str(value) for value in values)
    if not hmac.compare_digest(kept_state.encode(), state.encode()):
        raise FlowCookieInvalid("state mismatch")
    return FlowState(
        state=kept_state, nonce=nonce, code_verifier=verifier, next_path=safe_next(next_path)
    )
