"""Account operations on the database: register, verify, login, refresh, logout, reset (#14).

Each function runs in the caller's session and commits what it changed. Answers that could
tell whether an email has an account are the same either way (no enumeration): register
and forgot-password always accept, login answers one 401 for an unknown email and a wrong
password, and both paths spend the same argon2 time.

Functions that should send an email return it; the router sends it after the response,
so a slow mail server neither delays the answer nor shows in its timing.
"""

import hashlib
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Final, Literal
from uuid import UUID

import structlog
from sqlalchemy import text
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts import emails
from watify.accounts.google import google_is_authoritative
from watify.accounts.locales import Locale
from watify.accounts.passwords import hash_password, verify_password
from watify.accounts.suspensions import lift_if_expired
from watify.accounts.tokens import (
    REFRESH_TOKEN_TTL,
    RESET_TOKEN_TTL,
    VERIFY_TOKEN_TTL,
    AccessTokenSigner,
    new_opaque_token,
    token_hash,
)
from watify.api.problems import PROBLEM_TYPE_BASE, ProblemError
from watify.mail import Email

logger = structlog.stdlib.get_logger("watify.accounts")

TERMS_NOT_ACCEPTED: Final = PROBLEM_TYPE_BASE + "terms-not-accepted"
TERMS_OUTDATED: Final = PROBLEM_TYPE_BASE + "terms-outdated"
EMAIL_NOT_VERIFIED: Final = PROBLEM_TYPE_BASE + "email-not-verified"
ACCOUNT_BANNED: Final = PROBLEM_TYPE_BASE + "account-banned"
INVALID_TOKEN: Final = PROBLEM_TYPE_BASE + "invalid-token"
WRONG_PASSWORD: Final = PROBLEM_TYPE_BASE + "wrong-password"
PASSWORD_REQUIRED: Final = PROBLEM_TYPE_BASE + "password-required"
GOOGLE_EMAIL_NOT_AUTHORITATIVE: Final = PROBLEM_TYPE_BASE + "google-email-not-authoritative"

type EmailPurpose = Literal["verify", "reset", "email_change"]

# The newest published terms version is the current one.
CURRENT_TERMS_SQL: Final = (
    "SELECT version FROM terms_versions WHERE published_at <= now() "
    "ORDER BY published_at DESC, version DESC LIMIT 1"
)


@dataclass(frozen=True)
class TermsVersion:
    version: str
    published_at: datetime


@dataclass(frozen=True)
class IssuedTokens:
    user_id: UUID
    access_token: str
    refresh_token: str
    expires_in: int


def invalid_credentials() -> ProblemError:
    return ProblemError(401, "The email or password is wrong.")


def invalid_refresh_token() -> ProblemError:
    return ProblemError(
        401,
        "The refresh token is not valid. Sign in again.",
        headers={"WWW-Authenticate": "Bearer"},
    )


def invalid_email_token() -> ProblemError:
    return ProblemError(
        400,
        "The link is not valid: it was used already, has expired, or is wrong.",
        type_=INVALID_TOKEN,
        title="Invalid or expired link",
    )


def normalised_email_sha256(email: str) -> str:
    """The `banned_identities` key: SHA-256 of the trimmed, lower-cased email."""
    return hashlib.sha256(email.strip().lower().encode()).hexdigest()


async def banned_identity(session: AsyncSession, email: str) -> bool:
    """Whether `email` belongs to an account deleted with an upheld strike or a ban (D-029), or
    while suspended, until that suspension would have ended (D-083)."""
    banned = await session.execute(
        text(
            "SELECT EXISTS (SELECT 1 FROM banned_identities WHERE email_sha256 = :sha "
            "AND (expires_at IS NULL OR expires_at > now()))"
        ),
        {"sha": normalised_email_sha256(email)},
    )
    return bool(banned.scalar_one())


# --- terms ------------------------------------------------------------------------------


async def current_terms(session: AsyncSession) -> TermsVersion | None:
    row = (
        await session.execute(
            text(
                "SELECT version, published_at FROM terms_versions WHERE published_at <= now() "
                "ORDER BY published_at DESC, version DESC LIMIT 1"
            )
        )
    ).first()
    return TermsVersion(version=row.version, published_at=row.published_at) if row else None


async def has_accepted_current_terms(session: AsyncSession, user_id: UUID) -> bool:
    accepted = await session.execute(
        text(
            "SELECT EXISTS (SELECT 1 FROM terms_acceptances "
            f"WHERE user_id = :user_id AND terms_version = ({CURRENT_TERMS_SQL}))"
        ),
        {"user_id": user_id},
    )
    return bool(accepted.scalar_one())


async def may_upload(session: AsyncSession, user_id: UUID) -> bool:
    """The conditions of `watify.accounts.deps.require_uploader`, for code without a request:
    an active account, not upload-banned, that has accepted the current terms."""
    await lift_if_expired(session, user_id)
    allowed = await session.execute(
        text("SELECT 1 FROM users WHERE id = :id AND status = 'active' AND NOT upload_banned"),
        {"id": user_id},
    )
    return allowed.first() is not None and await has_accepted_current_terms(session, user_id)


async def accept_current_terms(session: AsyncSession, user_id: UUID, terms_version: str) -> None:
    """Record that the user accepted `terms_version`, which must be the current version."""
    current = await current_terms(session)
    if current is None or current.version != terms_version:
        raise ProblemError(
            409,
            "These terms are not the current ones. Show the current terms and try again.",
            type_=TERMS_OUTDATED,
            title="Terms outdated",
            extensions={"current_terms_version": current.version if current else None},
        )
    await session.execute(
        text(
            "INSERT INTO terms_acceptances (user_id, terms_version) VALUES (:user_id, :version) "
            "ON CONFLICT DO NOTHING"
        ),
        {"user_id": user_id, "version": terms_version},
    )
    await session.commit()


# --- tokens -----------------------------------------------------------------------------


async def _create_email_token(
    session: AsyncSession, user_id: UUID, purpose: EmailPurpose, ttl: timedelta
) -> str:
    token = new_opaque_token()
    await session.execute(
        text(
            "INSERT INTO email_tokens (user_id, purpose, token_hash, expires_at) "
            "VALUES (:user_id, :purpose, :token_hash, now() + :ttl)"
        ),
        {"user_id": user_id, "purpose": purpose, "token_hash": token_hash(token), "ttl": ttl},
    )
    return token


async def lock_email_token_user(session: AsyncSession, token: str, purpose: EmailPurpose) -> None:
    """Take the account lock before a credential writer consumes its email token."""
    await session.execute(
        text(
            "SELECT id FROM users WHERE id = (SELECT user_id FROM email_tokens "
            "WHERE token_hash = :token_hash AND purpose = :purpose "
            "AND used_at IS NULL AND expires_at > now()) FOR NO KEY UPDATE"
        ),
        {"token_hash": token_hash(token), "purpose": purpose},
    )


async def _consume_email_token(
    session: AsyncSession, token: str, purpose: EmailPurpose
) -> UUID | None:
    """Mark a live token used exactly once and return its user, if any."""
    await lock_email_token_user(session, token, purpose)
    row = (
        await session.execute(
            text(
                "UPDATE email_tokens SET used_at = now() "
                "WHERE token_hash = :token_hash AND purpose = :purpose "
                "AND used_at IS NULL AND expires_at > now() RETURNING user_id"
            ),
            {"token_hash": token_hash(token), "purpose": purpose},
        )
    ).first()
    return row.user_id if row else None


async def _issue_tokens(
    session: AsyncSession, signer: AccessTokenSigner, user_id: UUID, family_id: UUID | None
) -> IssuedTokens:
    """A new refresh token in `family_id` (a new family when None) and an access token."""
    refresh = new_opaque_token()
    await session.execute(
        text(
            "INSERT INTO refresh_tokens (user_id, token_hash, family_id, expires_at) "
            "VALUES (:user_id, :token_hash, coalesce(:family_id, uuidv7()), now() + :ttl)"
        ),
        {
            "user_id": user_id,
            "token_hash": token_hash(refresh),
            "family_id": family_id,
            "ttl": REFRESH_TOKEN_TTL,
        },
    )
    return IssuedTokens(
        user_id=user_id,
        access_token=signer.issue(user_id),
        refresh_token=refresh,
        expires_in=int(signer.ttl.total_seconds()),
    )


async def _revoke_family(session: AsyncSession, family_id: UUID) -> None:
    await session.execute(
        text(
            "UPDATE refresh_tokens SET revoked_at = now() "
            "WHERE family_id = :family_id AND revoked_at IS NULL"
        ),
        {"family_id": family_id},
    )


async def _revoke_all(session: AsyncSession, user_id: UUID) -> None:
    await session.execute(
        text(
            "UPDATE refresh_tokens SET revoked_at = now() "
            "WHERE user_id = :user_id AND revoked_at IS NULL"
        ),
        {"user_id": user_id},
    )


def banned_problem(banned_until: datetime | None, reason: str | None) -> ProblemError:
    """403 `account-banned`, as login answers it (D-083)."""
    return ProblemError(
        403,
        "This account is banned.",
        type_=ACCOUNT_BANNED,
        headers={"Cache-Control": "no-store"},
        extensions={"banned_until": banned_until, "reason": reason},
    )


async def account_banned(
    session: AsyncSession, user_id: UUID, banned_until: datetime | None
) -> ProblemError:
    """`banned_problem` with the reason of the latest ban or suspension."""
    reason = (
        await session.execute(
            text(
                "SELECT reason_for_user FROM moderation_actions WHERE target_type = 'user' "
                "AND target_id = :id AND action IN ('ban', 'suspend') "
                "ORDER BY created_at DESC, id DESC LIMIT 1"
            ),
            {"id": user_id},
        )
    ).scalar_one_or_none()
    return banned_problem(banned_until, reason)


# --- operations -------------------------------------------------------------------------


async def register(
    session: AsyncSession,
    *,
    email: str,
    password: str,
    display_name: str,
    terms_version: str,
    web_url: str,
    locale: Locale | None,
    request_locale: Locale,
) -> Email | None:
    """Create an unverified account that has accepted `terms_version`; returns the email to send.

    An address that already has a verified account gets a notice instead; an unverified one
    is taken over by this registration (new password and name, earlier links void), so only
    whoever reads the mailbox can finish signing up (ADR 0034). A banned identity (D-029)
    gets nothing. All three answer like a new registration.
    """
    current = await current_terms(session)
    if current is None or current.version != terms_version:
        raise ProblemError(
            409,
            "These terms are not the current ones. Show the current terms and try again.",
            type_=TERMS_OUTDATED,
            title="Terms outdated",
            extensions={"current_terms_version": current.version if current else None},
        )

    password_hash = await hash_password(password)

    if await banned_identity(session, email):
        logger.info("registration refused: banned identity")
        return None

    created = (
        await session.execute(
            text(
                "INSERT INTO users (email, password_hash, display_name, locale) "
                "VALUES (:email, :password_hash, :display_name, :locale) "
                "ON CONFLICT (email) DO NOTHING RETURNING id, email"
            ),
            {
                "email": email,
                "password_hash": password_hash,
                "display_name": display_name,
                "locale": locale,
            },
        )
    ).first()

    if created is None:
        existing = (
            await session.execute(
                text(
                    "SELECT id, email, email_verified_at, status, locale FROM users "
                    "WHERE email = CAST(:email AS citext) FOR UPDATE"
                ),
                {"email": email},
            )
        ).one()
        if existing.status != "active" and not await lift_if_expired(session, existing.id):
            return None
        if existing.email_verified_at is not None:
            await session.commit()
            return emails.account_exists_email(
                existing.email, web_url, locale=existing.locale or request_locale
            )
        locale = locale or existing.locale
        await session.execute(
            text(
                "UPDATE users SET password_hash = :password_hash, display_name = :display_name, "
                "locale = :locale, updated_at = now() WHERE id = :id"
            ),
            {
                "id": existing.id,
                "password_hash": password_hash,
                "display_name": display_name,
                "locale": locale,
            },
        )
        await session.execute(
            text(
                "UPDATE email_tokens SET used_at = now() "
                "WHERE user_id = :id AND purpose = 'verify' AND used_at IS NULL"
            ),
            {"id": existing.id},
        )
        user_id, address = existing.id, existing.email
    else:
        user_id, address = created.id, created.email

    await session.execute(
        text(
            "INSERT INTO terms_acceptances (user_id, terms_version) VALUES (:user_id, :version) "
            "ON CONFLICT DO NOTHING"
        ),
        {"user_id": user_id, "version": terms_version},
    )
    token = await _create_email_token(session, user_id, "verify", VERIFY_TOKEN_TTL)
    await session.commit()
    return emails.verification_email(
        address, display_name, emails.verify_link(web_url, token), locale=locale or request_locale
    )


async def verify_email(session: AsyncSession, token: str) -> None:
    user_id = await _consume_email_token(session, token, "verify")
    if user_id is None:
        raise invalid_email_token()
    await session.execute(
        text(
            "UPDATE users SET email_verified_at = coalesce(email_verified_at, now()), "
            "updated_at = now() WHERE id = :id"
        ),
        {"id": user_id},
    )
    await session.commit()


async def login(
    session: AsyncSession, signer: AccessTokenSigner, *, email: str, password: str
) -> IssuedTokens:
    user = (
        await session.execute(
            text(
                "SELECT id, password_hash, email_verified_at, status FROM users "
                "WHERE email = CAST(:email AS citext)"
            ),
            {"email": email},
        )
    ).first()
    valid, new_hash = await verify_password(password, user.password_hash if user else None)
    if user is None or not valid or user.status == "deleted":
        raise invalid_credentials()
    # Serialize token issue with bans, and recheck credentials after taking the lock.
    user = (
        await session.execute(
            text(
                "SELECT id, email_verified_at, status, banned_until FROM users "
                "WHERE id = :id AND email = CAST(:email AS citext) AND password_hash = :hash "
                "AND status <> 'deleted' FOR NO KEY UPDATE"
            ),
            {"id": user.id, "email": email, "hash": user.password_hash},
        )
    ).first()
    if user is None:
        raise invalid_credentials()
    lifted = user.status == "banned" and await lift_if_expired(session, user.id)
    if user.status == "banned" and not lifted:
        raise await account_banned(session, user.id, user.banned_until)
    if user.email_verified_at is None:
        if lifted:
            await session.commit()
        raise ProblemError(
            403,
            "Confirm your email first: open the link we sent you, or sign up again to get "
            "a new one.",
            type_=EMAIL_NOT_VERIFIED,
            title="Email not verified",
        )
    if new_hash is not None:
        await session.execute(
            text("UPDATE users SET password_hash = :hash WHERE id = :id"),
            {"hash": new_hash, "id": user.id},
        )
    issued = await _issue_tokens(session, signer, user.id, family_id=None)
    await session.commit()
    return issued


async def refresh(session: AsyncSession, signer: AccessTokenSigner, token: str) -> IssuedTokens:
    """Rotate a refresh token. Presenting a used or revoked one revokes its whole family."""
    params = {"token_hash": token_hash(token)}
    user = (
        await session.execute(
            text(
                "SELECT id, status FROM users WHERE id = "
                "(SELECT user_id FROM refresh_tokens WHERE token_hash = :token_hash) "
                "FOR NO KEY UPDATE"
            ),
            params,
        )
    ).first()
    if user is None:
        raise invalid_refresh_token()
    lifted = user.status == "banned" and await lift_if_expired(session, user.id)
    row = (
        await session.execute(
            text(
                "SELECT rt.id, rt.user_id, rt.family_id, rt.used_at, rt.revoked_at, "
                "rt.expires_at > now() AS live FROM refresh_tokens AS rt "
                "WHERE rt.token_hash = :token_hash FOR UPDATE OF rt"
            ),
            params,
        )
    ).first()
    if row is None:
        raise invalid_refresh_token()
    if (
        row.used_at is not None
        or row.revoked_at is not None
        or (user.status != "active" and not lifted)
    ):
        if row.used_at is not None and row.revoked_at is None:
            logger.warning("refresh token reused: family revoked", user_id=str(row.user_id))
        await _revoke_family(session, row.family_id)
        await session.commit()
        raise invalid_refresh_token()
    if not row.live:
        if lifted:
            await session.commit()
        raise invalid_refresh_token()
    await session.execute(
        text("UPDATE refresh_tokens SET used_at = now() WHERE id = :id"), {"id": row.id}
    )
    issued = await _issue_tokens(session, signer, row.user_id, family_id=row.family_id)
    await session.commit()
    return issued


async def logout(session: AsyncSession, token: str) -> None:
    """Revoke the family of `token`; unknown tokens are ignored."""
    await session.execute(
        text(
            "UPDATE refresh_tokens SET revoked_at = now() WHERE revoked_at IS NULL "
            "AND family_id = (SELECT family_id FROM refresh_tokens WHERE token_hash = :h)"
        ),
        {"h": token_hash(token)},
    )
    await session.commit()


async def forgot_password(
    session: AsyncSession, *, email: str, web_url: str, request_locale: Locale
) -> Email | None:
    user = (
        await session.execute(
            text(
                "SELECT id, email, status, locale FROM users "
                "WHERE email = CAST(:email AS citext) AND status <> 'deleted' FOR NO KEY UPDATE"
            ),
            {"email": email},
        )
    ).first()
    if user is None:
        return None
    if user.status != "active" and not await lift_if_expired(session, user.id):
        return None
    token = await _create_email_token(session, user.id, "reset", RESET_TOKEN_TTL)
    await session.commit()
    return emails.reset_email(
        user.email, emails.reset_link(web_url, token), locale=user.locale or request_locale
    )


async def reset_password(session: AsyncSession, *, token: str, password: str) -> None:
    """Set a new password, confirm the email, void other reset links, sign out everywhere."""
    password_hash = await hash_password(password)
    user_id = await _consume_email_token(session, token, "reset")
    if user_id is None:
        raise invalid_email_token()
    await lift_if_expired(session, user_id)
    updated = (
        await session.execute(
            text(
                "UPDATE users SET password_hash = :hash, "
                "email_verified_at = coalesce(email_verified_at, now()), updated_at = now() "
                "WHERE id = :id AND status = 'active' RETURNING id"
            ),
            {"hash": password_hash, "id": user_id},
        )
    ).first()
    if updated is None:
        await session.rollback()
        raise invalid_email_token()
    await session.execute(
        text(
            "UPDATE email_tokens SET used_at = now() "
            "WHERE user_id = :id AND purpose = 'reset' AND used_at IS NULL"
        ),
        {"id": user_id},
    )
    await _revoke_all(session, user_id)
    await session.commit()


async def verify_account_password(session: AsyncSession, user_id: UUID, password: str) -> None:
    """Re-authenticate a signed-in user (#16): raises 403 unless `password` is theirs.

    A 403, not a 401, so a client does not mistake it for an expired access token. An account
    with no password (it signed up through Google) gets 403 `password-required`: it sets one
    through "forgot password", whose emailed link proves the mailbox (ADR 0059). A hash
    whose parameters are out of date is replaced; the caller commits.
    """
    stored = (
        await session.execute(
            text("SELECT password_hash FROM users WHERE id = :id"), {"id": user_id}
        )
    ).scalar_one_or_none()
    if stored is None:
        raise ProblemError(
            403,
            "This account has no password yet. Use 'forgot password' to set one, then try again.",
            type_=PASSWORD_REQUIRED,
            title="Password required",
        )
    valid, new_hash = await verify_password(password, stored)
    if not valid:
        raise ProblemError(
            403, "The password is wrong.", type_=WRONG_PASSWORD, title="Wrong password"
        )
    if new_hash is not None:
        await session.execute(
            text("UPDATE users SET password_hash = :hash WHERE id = :id"),
            {"hash": new_hash, "id": user_id},
        )


async def change_password(
    session: AsyncSession,
    signer: AccessTokenSigner,
    *,
    user_id: UUID,
    current_password: str,
    new_password: str,
) -> IssuedTokens:
    """Set a new password, sign out every session and start a new one for the caller (#16)."""
    await verify_account_password(session, user_id, current_password)
    password_hash = await hash_password(new_password)
    await session.execute(
        text("UPDATE users SET password_hash = :hash, updated_at = now() WHERE id = :id"),
        {"hash": password_hash, "id": user_id},
    )
    await _revoke_all(session, user_id)
    issued = await _issue_tokens(session, signer, user_id, family_id=None)
    await session.commit()
    return issued


# --- Google sign-in (#15, D-010) ----------------------------------------------------------

GOOGLE: Final = "google"
MAX_DISPLAY_NAME: Final = 50
FALLBACK_DISPLAY_NAME: Final = "Watify user"


@dataclass(frozen=True)
class GoogleSignIn:
    issued: IssuedTokens
    new_account: bool


class _Collided(Exception):
    """Another sign-in created the same user or identity first; look again."""


def google_display_name(name: str | None, email: str) -> str:
    """Google's name, trimmed to fit a display name, or the email's local part."""
    for candidate in (name or "", email.partition("@")[0]):
        cleaned = " ".join(candidate.split())[:MAX_DISPLAY_NAME].strip()
        if cleaned:
            return cleaned
    return FALLBACK_DISPLAY_NAME


def _email_not_authoritative() -> ProblemError:
    # The same answer whether or not an account has this email: nothing to enumerate.
    return ProblemError(
        403,
        "Google cannot confirm that this email address is still yours. Sign up or sign in "
        "with your email address and password instead.",
        type_=GOOGLE_EMAIL_NOT_AUTHORITATIVE,
        title="Google not authoritative for this email",
        headers={"Cache-Control": "no-store"},
    )


def _account_being_deleted() -> ProblemError:
    # The deletion job removes the row (and its Google identity) within minutes.
    return ProblemError(
        409,
        "This account is being deleted. Try again later to start a new one.",
        headers={"Cache-Control": "no-store"},
    )


async def _banned_identity_problem(session: AsyncSession, email: str) -> ProblemError | None:
    """403 `account-banned` when `email` matches a live `banned_identities` row (D-029)."""
    rows = (
        await session.execute(
            text(
                "SELECT expires_at FROM banned_identities WHERE email_sha256 = :sha "
                "AND (expires_at IS NULL OR expires_at > now())"
            ),
            {"sha": normalised_email_sha256(email)},
        )
    ).all()
    if not rows:
        return None
    ends = [row.expires_at for row in rows]
    return banned_problem(None if None in ends else max(ends), None)


async def _link_identity(session: AsyncSession, user_id: UUID, subject: str) -> None:
    linked = (
        await session.execute(
            text(
                "INSERT INTO auth_identities (user_id, provider, subject) "
                "VALUES (:user_id, 'google', :subject) "
                "ON CONFLICT (provider, subject) DO NOTHING RETURNING id"
            ),
            {"user_id": user_id, "subject": subject},
        )
    ).first()
    if linked is None:
        raise _Collided


async def _take_over(session: AsyncSession, user_id: UUID) -> None:
    """D-010: whoever registered an address they could not confirm loses the account.

    The password goes, every refresh token family is revoked, every outstanding email link
    (verify, reset, email change) dies, and the email counts as verified: Google vouched for it.
    """
    await session.execute(
        text(
            "UPDATE users SET password_hash = NULL, email_verified_at = now(), "
            "updated_at = now() WHERE id = :id"
        ),
        {"id": user_id},
    )
    await _revoke_all(session, user_id)
    await session.execute(
        text("UPDATE email_tokens SET used_at = now() WHERE user_id = :id AND used_at IS NULL"),
        {"id": user_id},
    )
    logger.warning("google sign-in took over an unverified account", user_id=str(user_id))


async def _check_not_banned(
    session: AsyncSession, user_id: UUID, status: str, banned_until: datetime | None
) -> None:
    if status == "deleted":
        raise _account_being_deleted()
    if status == "banned" and not await lift_if_expired(session, user_id):
        raise await account_banned(session, user_id, banned_until)


async def _google_sign_in_once(
    session: AsyncSession,
    signer: AccessTokenSigner,
    *,
    subject: str,
    email: str,
    hosted_domain: str | None,
    name: str | None,
    locale: Locale | None,
) -> GoogleSignIn:
    banned = await _banned_identity_problem(session, email)
    if banned is not None:
        logger.info("google sign-in refused: banned identity")
        raise banned

    # A known Google identity: its account, whatever its email is now.
    known = (
        await session.execute(
            text(
                "SELECT u.id, u.status, u.banned_until FROM auth_identities AS i "
                "JOIN users AS u ON u.id = i.user_id "
                "WHERE i.provider = 'google' AND i.subject = :subject FOR NO KEY UPDATE OF u"
            ),
            {"subject": subject},
        )
    ).first()
    if known is not None:
        await _check_not_banned(session, known.id, known.status, known.banned_until)
        issued = await _issue_tokens(session, signer, known.id, family_id=None)
        await session.commit()
        return GoogleSignIn(issued=issued, new_account=False)

    # D-101: past this point the email decides which account it is, so Google must run its
    # mailbox. Otherwise refuse before any write: no link, no takeover, no new account.
    if not google_is_authoritative(email, hosted_domain):
        logger.info("google sign-in refused: google not authoritative for the email")
        raise _email_not_authoritative()

    # An account with the same email: link it, or take it over when it is unverified.
    existing = (
        await session.execute(
            text(
                "SELECT id, status, banned_until, email_verified_at FROM users "
                "WHERE email = CAST(:email AS citext) FOR NO KEY UPDATE"
            ),
            {"email": email},
        )
    ).first()
    if existing is not None:
        await _check_not_banned(session, existing.id, existing.status, existing.banned_until)
        if existing.email_verified_at is None:
            await _take_over(session, existing.id)
        await _link_identity(session, existing.id, subject)
        issued = await _issue_tokens(session, signer, existing.id, family_id=None)
        await session.commit()
        logger.info("google identity linked", user_id=str(existing.id))
        return GoogleSignIn(issued=issued, new_account=False)

    # Nobody: a new account with a verified email, no password and no terms accepted yet, so
    # posting waits for `POST /me/terms` (D-029).
    created = (
        await session.execute(
            text(
                "INSERT INTO users (email, display_name, locale, email_verified_at) "
                "VALUES (:email, :display_name, :locale, now()) "
                "ON CONFLICT (email) DO NOTHING RETURNING id"
            ),
            {
                "email": email,
                "display_name": google_display_name(name, email),
                "locale": locale,
            },
        )
    ).first()
    if created is None:
        raise _Collided
    await _link_identity(session, created.id, subject)
    issued = await _issue_tokens(session, signer, created.id, family_id=None)
    await session.commit()
    logger.info("account created through google", user_id=str(created.id))
    return GoogleSignIn(issued=issued, new_account=True)


async def google_sign_in(
    session: AsyncSession,
    signer: AccessTokenSigner,
    *,
    subject: str,
    email: str,
    hosted_domain: str | None,
    name: str | None,
    locale: Locale | None,
) -> GoogleSignIn:
    """Sign in the owner of a verified Google identity (D-010), creating the account if needed.

    `email` must be one Google reports as verified. In order: a banned identity (D-029) is
    refused; a known identity signs in its account; otherwise, unless Google is authoritative
    for the email (Gmail, or `hosted_domain` is the email's domain, D-101), 403
    `google-email-not-authoritative`; otherwise an account with the same email is linked,
    after a takeover when its email was never confirmed; otherwise a new account is made.
    Banned accounts answer 403 `account-banned` as login does, an account being deleted 409.
    Two first sign-ins at once both succeed: the loser of the race looks again.
    """
    for attempt in range(2):
        try:
            return await _google_sign_in_once(
                session,
                signer,
                subject=subject,
                email=email,
                hosted_domain=hosted_domain,
                name=name,
                locale=locale,
            )
        except _Collided, IntegrityError:
            await session.rollback()
            logger.info("google sign-in raced another one", attempt=attempt + 1)
            if attempt:
                break
    raise ProblemError(
        409,
        "Another sign-in for this account was running. Try again.",
        headers={"Cache-Control": "no-store"},
    )
