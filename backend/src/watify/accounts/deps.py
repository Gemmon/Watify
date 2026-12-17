"""FastAPI dependencies for signed-in requests.

- `current_user`: a valid `Authorization: Bearer <access token>` of an active account.
- `optional_user`: the same user, or None when the request carries no token; for reads
  that anyone may make.
- `require_current_terms`: as `current_user`, and the account has accepted the current terms
  version; every endpoint that lets a user publish uses it (D-029; tracks #9, comments #21).
  Otherwise it answers 403 with the problem type `terms-not-accepted`.
- `require_uploader`: as `require_current_terms`, and the account is not upload-banned (three
  upheld copyright strikes, D-029); every track upload step uses it. Otherwise 403 with the
  problem type `upload-banned`. The worker asks the same of a track's owner with
  `watify.accounts.service.may_upload`; change both together.
- `require_admin`: as `current_user`, and the account has the `admin` role (#26).
- `account_owner`: as `current_user`, but a banned account passes too, so a banned person can
  still delete their account (D-029, D-059). Used by `DELETE /me` only.
"""

from dataclasses import dataclass
from typing import Annotated
from uuid import UUID

from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts.ratelimit import RateLimiter
from watify.accounts.service import TERMS_NOT_ACCEPTED, has_accepted_current_terms
from watify.accounts.suspensions import lift_if_expired
from watify.accounts.tokens import AccessTokenSigner, InvalidAccessToken
from watify.api.problems import PROBLEM_TYPE_BASE, ProblemError
from watify.db import get_session

UPLOAD_BANNED = PROBLEM_TYPE_BASE + "upload-banned"

_bearer = HTTPBearer(auto_error=False, description="Access token from /auth/login or /auth/refresh")


@dataclass(frozen=True)
class CurrentUser:
    id: UUID
    email: str
    role: str
    upload_banned: bool = False


def get_signer(request: Request) -> AccessTokenSigner:
    signer: AccessTokenSigner | None = request.app.state.access_tokens
    if signer is None:
        raise ProblemError(503, "Sign-in is not configured on this server.")
    return signer


def get_rate_limiter(request: Request) -> RateLimiter:
    limiter: RateLimiter = request.app.state.rate_limiter
    return limiter


def _unauthorized(detail: str) -> ProblemError:
    return ProblemError(401, detail, headers={"WWW-Authenticate": "Bearer"})


async def _authenticate(
    credentials: HTTPAuthorizationCredentials | None,
    signer: AccessTokenSigner,
    session: AsyncSession,
    statuses: tuple[str, ...],
) -> CurrentUser:
    if credentials is None:
        raise _unauthorized("Sign in to do this.")
    try:
        user_id = signer.verify(credentials.credentials)
    except InvalidAccessToken as exc:
        raise _unauthorized("The access token is not valid or has expired.") from exc
    query = text(
        "SELECT id, email, role, upload_banned, status, "
        "status = 'banned' AND banned_until <= now() AS suspension_due "
        "FROM users WHERE id = :id"
    )
    params = {"id": user_id}
    row = (await session.execute(query, params)).first()
    if row is not None and row.suspension_due:
        if await lift_if_expired(session, user_id):
            await session.commit()
        row = (await session.execute(query, params)).first()
    if row is None or row.status not in statuses:
        raise _unauthorized("The account is not active.")
    return CurrentUser(id=row.id, email=row.email, role=row.role, upload_banned=row.upload_banned)


async def current_user(
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
    signer: Annotated[AccessTokenSigner, Depends(get_signer)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> CurrentUser:
    return await _authenticate(credentials, signer, session, ("active",))


async def account_owner(
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
    signer: Annotated[AccessTokenSigner, Depends(get_signer)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> CurrentUser:
    return await _authenticate(credentials, signer, session, ("active", "banned"))


async def optional_user(
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
    request: Request,
    session: Annotated[AsyncSession, Depends(get_session)],
) -> CurrentUser | None:
    """The signed-in user, or None without an Authorization header (public reads).

    A token that is sent but not valid still answers 401, so a client notices it.
    """
    if credentials is None:
        return None
    return await current_user(credentials, get_signer(request), session)


async def require_current_terms(
    user: Annotated[CurrentUser, Depends(current_user)],
    session: Annotated[AsyncSession, Depends(get_session)],
) -> CurrentUser:
    if not await has_accepted_current_terms(session, user.id):
        raise ProblemError(
            403,
            "Accept the current terms of use before posting.",
            type_=TERMS_NOT_ACCEPTED,
            title="Terms not accepted",
        )
    return user


async def require_uploader(
    user: Annotated[CurrentUser, Depends(require_current_terms)],
) -> CurrentUser:
    if user.upload_banned:
        raise ProblemError(
            403,
            "Uploading is switched off for this account after repeated upheld copyright "
            "complaints.",
            type_=UPLOAD_BANNED,
            title="Uploads banned",
        )
    return user


async def require_admin(user: Annotated[CurrentUser, Depends(current_user)]) -> CurrentUser:
    if user.role != "admin":
        raise ProblemError(403, "Only administrators can do this.")
    return user
