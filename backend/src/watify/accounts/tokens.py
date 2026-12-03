"""Access JWTs and opaque refresh and email tokens (D-022).

Access token: HS256 JWT with a `kid` header, valid 15 minutes. Keys come from
`JWT_SIGNING_KEYS`; new tokens are signed with the active key and any listed key verifies,
so a key rotates without signing anyone out (docs/operations/auth-keys.md).

Refresh and email tokens are random 256-bit values; only their SHA-256 is stored.
"""

import hashlib
import secrets
from collections.abc import Mapping
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Final
from uuid import UUID

import jwt
import structlog

from watify.settings import Settings

ACCESS_TOKEN_TTL: Final = timedelta(minutes=15)
REFRESH_TOKEN_TTL: Final = timedelta(days=30)
VERIFY_TOKEN_TTL: Final = timedelta(hours=24)
RESET_TOKEN_TTL: Final = timedelta(hours=1)

ISSUER: Final = "watify"
ALGORITHM: Final = "HS256"

# Used only when ENVIRONMENT is local or test and JWT_SIGNING_KEYS is empty, so a fresh
# checkout runs without setup. Production never falls back to it.
DEV_KEYS: Final = {"dev": "watify-local-development-key-not-a-secret"}

logger = structlog.stdlib.get_logger("watify.accounts")


class InvalidAccessToken(Exception):
    """The access token is malformed, expired, or signed with an unknown key."""


@dataclass(frozen=True)
class AccessTokenSigner:
    keys: Mapping[str, str]
    active_kid: str
    ttl: timedelta = ACCESS_TOKEN_TTL

    def issue(self, user_id: UUID, *, now: datetime | None = None) -> str:
        issued = now or datetime.now(UTC)
        claims = {
            "iss": ISSUER,
            "sub": str(user_id),
            "iat": int(issued.timestamp()),
            "exp": int((issued + self.ttl).timestamp()),
        }
        return jwt.encode(  # pyright: ignore[reportUnknownMemberType] (crypto key types)
            claims,
            self.keys[self.active_kid],
            algorithm=ALGORITHM,
            headers={"kid": self.active_kid},
        )

    def verify(self, token: str) -> UUID:
        """The user id in a valid token; raises InvalidAccessToken otherwise."""
        try:
            kid = jwt.get_unverified_header(token).get("kid")
            key = self.keys.get(kid) if isinstance(kid, str) else None
            if key is None:
                raise InvalidAccessToken("unknown key id")
            claims = jwt.decode(  # pyright: ignore[reportUnknownMemberType]
                token,
                key,
                algorithms=[ALGORITHM],
                issuer=ISSUER,
                options={"require": ["exp", "iat", "sub", "iss"]},
            )
            return UUID(str(claims["sub"]))
        except (jwt.PyJWTError, ValueError) as exc:
            raise InvalidAccessToken(str(exc)) from exc


def make_signer(settings: Settings) -> AccessTokenSigner | None:
    """The signer for these settings, or None in production when no key is configured."""
    keys = {kid: key.get_secret_value() for kid, key in settings.jwt_signing_keys.items()}
    if not keys:
        if settings.environment == "production":
            logger.error("JWT_SIGNING_KEYS is not set: sign-in answers 503")
            return None
        keys = dict(DEV_KEYS)
    active = settings.jwt_active_kid or next(iter(keys))
    return AccessTokenSigner(keys=keys, active_kid=active)


def new_opaque_token() -> str:
    """A random 256-bit token, URL-safe."""
    return secrets.token_urlsafe(32)


def token_hash(token: str) -> bytes:
    return hashlib.sha256(token.encode()).digest()
