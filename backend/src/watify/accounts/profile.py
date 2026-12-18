"""The signed-in user's own profile, avatar and email address (#16, D-029, D-059).

The profile is user-generated content: the word filter of D-054 applies to the display name
and the bio, other users report it (`target_type = user`), and a moderator clears the bio and
avatar (`clear_profile`, D-043). A cleared profile can be edited again.

Avatar: `POST /me/avatar` hands out a presigned PUT for a new object `avatars/<user>/<id>`;
`PATCH /me` with that `avatar_id` checks the object (size, image signature) and makes it the
avatar. Until then the profile still shows the old one.

Email change: `request_email_change` mails a link to the new address; the account keeps the
old address until `confirm_email_change` consumes the token (24 hours, once).
"""

import asyncio
import secrets
from dataclasses import dataclass
from datetime import datetime
from typing import Final
from uuid import UUID

import structlog
from sqlalchemy import text
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from watify import queue
from watify.accounts import emails
from watify.accounts.locales import Locale
from watify.accounts.service import (
    banned_identity,
    invalid_email_token,
    lock_email_token_user,
    verify_account_password,
)
from watify.accounts.suspensions import lift_if_expired
from watify.accounts.tokens import VERIFY_TOKEN_TTL, new_opaque_token, token_hash
from watify.api.problems import ProblemError
from watify.domain.comments import find_blocked_word
from watify.mail import Email
from watify.storage import Storage, avatar_key

logger = structlog.stdlib.get_logger("watify.accounts")

AVATAR_CONTENT_TYPES: Final = ("image/jpeg", "image/png", "image/webp")
AVATAR_MAX_BYTES: Final = 5 * 1024 * 1024
MAX_BIO_LENGTH: Final = 500
MAX_DISPLAY_NAME_LENGTH: Final = 50
AVATAR_NOT_UPLOADED: Final = "https://watify.app/problems/avatar-not-uploaded"

_AVATAR_ID_LENGTH: Final = 32
_HEX: Final = frozenset("0123456789abcdef")


@dataclass(frozen=True)
class Profile:
    id: UUID
    email: str
    display_name: str
    locale: Locale | None
    bio: str | None
    avatar_key: str | None
    role: str
    has_password: bool
    upload_banned: bool
    email_verified: bool
    terms_accepted: bool
    created_at: datetime
    status: str
    banned_until: datetime | None


def new_avatar_id() -> str:
    return secrets.token_hex(_AVATAR_ID_LENGTH // 2)


def is_avatar_id(value: str) -> bool:
    return len(value) == _AVATAR_ID_LENGTH and set(value) <= _HEX


def looks_like_image(head: bytes) -> bool:
    """JPEG, PNG or WebP by its first bytes; the PUT's Content-Type is the client's word."""
    return (
        head.startswith(b"\xff\xd8\xff")
        or head.startswith(b"\x89PNG\r\n\x1a\n")
        or (head[:4] == b"RIFF" and head[8:12] == b"WEBP")
    )


async def get_profile(session: AsyncSession, user_id: UUID) -> Profile:
    row = (
        await session.execute(
            text(
                "SELECT u.id, u.email, u.display_name, u.locale, u.bio, u.avatar_key, u.role, "
                "u.password_hash IS NOT NULL AS has_password, u.upload_banned, "
                "u.email_verified_at IS NOT NULL AS email_verified, u.created_at, "
                "u.status, u.banned_until, "
                "EXISTS (SELECT 1 FROM terms_acceptances a WHERE a.user_id = u.id AND "
                "a.terms_version = (SELECT version FROM terms_versions "
                "WHERE published_at <= now() ORDER BY published_at DESC, version DESC LIMIT 1)"
                ") AS terms_accepted FROM users u WHERE u.id = :id"
            ),
            {"id": user_id},
        )
    ).one()
    return Profile(
        id=row.id,
        email=row.email,
        display_name=row.display_name,
        locale=row.locale,
        bio=row.bio,
        avatar_key=row.avatar_key,
        role=row.role,
        has_password=row.has_password,
        upload_banned=row.upload_banned,
        email_verified=row.email_verified,
        terms_accepted=row.terms_accepted,
        created_at=row.created_at,
        status=row.status,
        banned_until=row.banned_until,
    )


def _check_words(value: str, blocked_words: list[str], field: str) -> None:
    if find_blocked_word(value, blocked_words) is not None:
        raise ProblemError(422, f"The {field} contains a word that is not allowed.")


async def _checked_avatar(storage: Storage, user_id: UUID, avatar_id: str) -> str:
    """The storage key of an uploaded avatar, after checking the object; 409 or 422 if not."""
    if not is_avatar_id(avatar_id):
        raise ProblemError(422, "`avatar_id` is not an id from POST /me/avatar.")
    key = avatar_key(str(user_id), avatar_id)
    size = await asyncio.to_thread(storage.head, key)
    if size is None:
        raise ProblemError(
            409,
            "The avatar has not been uploaded yet: PUT the image to the URL first.",
            type_=AVATAR_NOT_UPLOADED,
            title="Avatar not uploaded",
        )
    head = await asyncio.to_thread(storage.read_start, key, 16) if size <= AVATAR_MAX_BYTES else b""
    if size > AVATAR_MAX_BYTES or head is None or not looks_like_image(head):
        await asyncio.to_thread(storage.delete, key)
        raise ProblemError(
            422,
            "The avatar must be a JPEG, PNG or WebP image of at most 5 MB; "
            "the upload was discarded.",
        )
    return key


@dataclass(frozen=True)
class ProfileUpdate:
    # The old avatar object, to delete after the caller commits.
    replaced_avatar_key: str | None
    display_name_changed: bool


async def update_profile(
    session: AsyncSession,
    storage: Storage,
    user_id: UUID,
    changes: dict[str, str | None],
    blocked_words: list[str],
) -> ProfileUpdate:
    """Apply the changes sent for `display_name`, `bio`, `avatar_id` and `locale`.

    `None` clears the bio, avatar or account language. The caller commits, then deletes
    `replaced_avatar_key`.
    """
    current = (
        await session.execute(
            text("SELECT display_name, avatar_key FROM users WHERE id = :id FOR UPDATE"),
            {"id": user_id},
        )
    ).one()
    assignments: list[str] = []
    params: dict[str, object] = {"id": user_id}
    replaced: str | None = None
    renamed = False

    if "display_name" in changes:
        name = (changes["display_name"] or "").strip()
        if not 1 <= len(name) <= MAX_DISPLAY_NAME_LENGTH:
            raise ProblemError(
                422, f"The display name needs 1 to {MAX_DISPLAY_NAME_LENGTH} characters."
            )
        _check_words(name, blocked_words, "display name")
        assignments.append("display_name = :display_name")
        params["display_name"] = name
        renamed = name != current.display_name
    if "bio" in changes:
        bio = (changes["bio"] or "").strip() or None
        if bio is not None:
            if len(bio) > MAX_BIO_LENGTH:
                raise ProblemError(422, f"The bio is at most {MAX_BIO_LENGTH} characters.")
            _check_words(bio, blocked_words, "bio")
        assignments.append("bio = :bio")
        params["bio"] = bio
    if "avatar_id" in changes:
        avatar_id = changes["avatar_id"]
        new_key = await _checked_avatar(storage, user_id, avatar_id) if avatar_id else None
        if new_key != current.avatar_key:
            replaced = current.avatar_key
        assignments.append("avatar_key = :avatar_key")
        params["avatar_key"] = new_key
    if "locale" in changes:
        assignments.append("locale = :locale")
        params["locale"] = changes["locale"]

    if assignments:
        await session.execute(
            # Only constants from this function are interpolated; values are bound.
            # nosemgrep: avoid-sqlalchemy-text
            text(f"UPDATE users SET {', '.join(assignments)}, updated_at = now() WHERE id = :id"),
            params,
        )
    if renamed:
        await queue.enqueue_and_wake(
            session, "search.reindex_owner_tracks", {"owner_id": str(user_id)}
        )
    return ProfileUpdate(replaced_avatar_key=replaced, display_name_changed=renamed)


# --- email address --------------------------------------------------------------------------


async def request_email_change(
    session: AsyncSession,
    *,
    user_id: UUID,
    password: str,
    new_email: str,
    web_url: str,
    request_locale: Locale,
) -> Email | None:
    """Mail a confirmation link to `new_email`; returns the email to send, or None.

    The answer is the same whether the address is free, taken or banned (no enumeration):
    a taken address gets the "someone tried to sign up" notice instead of a link. The
    account keeps its old address until the link is used.
    """
    await verify_account_password(session, user_id, password)
    current = (
        await session.execute(
            text("SELECT email, display_name, locale FROM users WHERE id = :id"), {"id": user_id}
        )
    ).one()
    if current.email.lower() == new_email.strip().lower():
        raise ProblemError(422, "That is already the address of this account.")

    taken = (
        await session.execute(
            text("SELECT locale FROM users WHERE email = CAST(:email AS citext)"),
            {"email": new_email},
        )
    ).one_or_none()
    if taken is not None:
        await session.commit()
        return emails.account_exists_email(
            new_email, web_url, locale=taken.locale or request_locale
        )
    if await banned_identity(session, new_email):
        await session.commit()
        return None

    await session.execute(
        text(
            "UPDATE email_tokens SET used_at = now() "
            "WHERE user_id = :id AND purpose = 'email_change' AND used_at IS NULL"
        ),
        {"id": user_id},
    )
    token = new_opaque_token()
    await session.execute(
        text(
            "INSERT INTO email_tokens (user_id, purpose, token_hash, new_email, expires_at) "
            "VALUES (:user_id, 'email_change', :token_hash, :new_email, now() + :ttl)"
        ),
        {
            "user_id": user_id,
            "token_hash": token_hash(token),
            "new_email": new_email,
            "ttl": VERIFY_TOKEN_TTL,
        },
    )
    await session.commit()
    return emails.email_change_email(
        new_email,
        current.display_name,
        emails.email_change_link(web_url, token),
        locale=current.locale or request_locale,
    )


async def confirm_email_change(
    session: AsyncSession, token: str, *, request_locale: Locale
) -> Email | None:
    """Switch the account to the new address; returns a notice for the old address."""
    await lock_email_token_user(session, token, "email_change")
    row = (
        await session.execute(
            text(
                "UPDATE email_tokens SET used_at = now() "
                "WHERE token_hash = :token_hash AND purpose = 'email_change' "
                "AND used_at IS NULL AND expires_at > now() RETURNING user_id, new_email"
            ),
            {"token_hash": token_hash(token)},
        )
    ).first()
    if row is None:
        raise invalid_email_token()
    await lift_if_expired(session, row.user_id)
    old = (
        await session.execute(
            text("SELECT email, locale FROM users WHERE id = :id AND status = 'active'"),
            {"id": row.user_id},
        )
    ).one_or_none()
    if old is None:
        await session.rollback()
        raise invalid_email_token()
    try:
        async with session.begin_nested():
            await session.execute(
                text(
                    "UPDATE users SET email = :email, "
                    "email_verified_at = coalesce(email_verified_at, now()), updated_at = now() "
                    "WHERE id = :id"
                ),
                {"email": row.new_email, "id": row.user_id},
            )
    except IntegrityError:
        # Someone registered the address after the link was sent.
        await session.rollback()
        raise invalid_email_token() from None
    await session.execute(
        text(
            "UPDATE email_tokens SET used_at = now() "
            "WHERE user_id = :id AND purpose = 'email_change' AND used_at IS NULL"
        ),
        {"id": row.user_id},
    )
    await session.commit()
    logger.info("email changed", user_id=str(row.user_id))
    return emails.email_changed_notice(
        old.email, row.new_email, locale=old.locale or request_locale
    )
