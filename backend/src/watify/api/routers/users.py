"""The signed-in user's profile, email, password, data export and account deletion (#16).

Profiles are user content (D-029): other people report them (`POST /reports`, `target_type`
`user`) and block them (D-043), moderators clear the bio and avatar, and the word filter of
D-054 applies to the display name and the bio. See ADR 0059 for what deletion removes.
"""

import asyncio
from datetime import UTC, datetime, timedelta
from typing import Annotated, Final, Literal
from uuid import UUID

import structlog
from fastapi import APIRouter, BackgroundTasks, Depends, Request, Response
from pydantic import BaseModel, EmailStr, Field

from watify.accounts import deletion, profile, ratelimit, service
from watify.accounts.deps import CurrentUser, account_owner, current_user
from watify.accounts.export import DataExport, build_export
from watify.accounts.locales import Locale
from watify.accounts.passwords import MAX_PASSWORD_LENGTH
from watify.accounts.ratelimit import RateLimiter
from watify.api.problems import problem_responses
from watify.api.routers.auth import (
    REFRESH_COOKIE,
    REFRESH_COOKIE_PATH,
    Accepted,
    AppSettings,
    Limiter,
    Mailer,
    Password,
    RequestLocale,
    Session,
    Signer,
    Tokens,
    is_android,
    send_later,
    token_answer,
)
from watify.api.routers.tracks import AppStorage
from watify.api.routers.uploads import UploadTarget
from watify.storage import avatar_key

router = APIRouter(tags=["users"])
logger = structlog.stdlib.get_logger("watify.accounts")

AVATAR_LINK_SECONDS: Final = 3600

SignedIn = Annotated[CurrentUser, Depends(current_user)]
AccountOwner = Annotated[CurrentUser, Depends(account_owner)]


class Me(BaseModel):
    id: UUID
    email: str
    email_verified: bool
    display_name: str
    locale: Locale | None = Field(description="Saved account language, null when unset")
    bio: str | None
    avatar_url: str | None = Field(description="Presigned link to the avatar, null without one")
    avatar_url_expires_at: datetime | None
    role: Literal["user", "admin"]
    has_password: bool = Field(
        description="False for an account that signed up through Google and has not set a "
        "password; password-confirmed actions then need 'forgot password' first"
    )
    upload_banned: bool
    terms_accepted: bool = Field(description="Whether the current terms version is accepted")
    created_at: datetime


class ProfileChanges(BaseModel):
    """Fields you send change; fields you leave out stay. `null` clears `bio` and
    `avatar_id` as well as `locale`; the display name cannot be cleared."""

    display_name: str | None = Field(default=None, max_length=profile.MAX_DISPLAY_NAME_LENGTH * 2)
    bio: str | None = Field(default=None, max_length=profile.MAX_BIO_LENGTH * 2)
    locale: Locale | None = Field(default=None, description="Send null to clear the language")
    avatar_id: str | None = Field(
        default=None,
        max_length=64,
        description="The `avatar_id` from `POST /me/avatar`, after the image was PUT",
    )


class AvatarRequest(BaseModel):
    content_type: Literal["image/jpeg", "image/png", "image/webp"]


class AvatarUpload(BaseModel):
    avatar_id: str = Field(description="Send it in `PATCH /me` once the image is uploaded")
    upload: UploadTarget = Field(description="PUT the image here (at most 5 MB)")


class EmailChangeRequest(BaseModel):
    new_email: EmailStr
    password: str = Field(max_length=MAX_PASSWORD_LENGTH, repr=False)


class PasswordChangeRequest(BaseModel):
    current_password: str = Field(max_length=MAX_PASSWORD_LENGTH, repr=False)
    new_password: Password


class DeleteAccountRequest(BaseModel):
    password: str = Field(max_length=MAX_PASSWORD_LENGTH, repr=False)


class DeletionScheduled(BaseModel):
    status: Literal["scheduled"] = "scheduled"
    message: str = "Your account is closed and its data is being deleted. Sign-in no longer works."


class AccountDeletionInfo(BaseModel):
    """What the public deletion page and the in-app screen show (Google Play needs the page)."""

    deleted: list[str] = Field(description="What deletion removes")
    kept: list[str] = Field(description="What stays, and why")
    steps: list[str]
    backup_retention_days: int
    confirm_with: Literal["password"] = "password"


def _me(user: profile.Profile, link: str | None, expires_at: datetime | None) -> Me:
    return Me(
        id=user.id,
        email=user.email,
        email_verified=user.email_verified,
        display_name=user.display_name,
        locale=user.locale,
        bio=user.bio,
        avatar_url=link,
        avatar_url_expires_at=expires_at,
        role="admin" if user.role == "admin" else "user",
        has_password=user.has_password,
        upload_banned=user.upload_banned,
        terms_accepted=user.terms_accepted,
        created_at=user.created_at,
    )


async def _answer(session: Session, storage: AppStorage, user: CurrentUser) -> Me:
    me = await profile.get_profile(session, user.id)
    if me.avatar_key is None:
        return _me(me, None, None)
    link = await asyncio.to_thread(storage.presign_get, me.avatar_key, AVATAR_LINK_SECONDS)
    return _me(me, link, datetime.now(UTC) + timedelta(seconds=AVATAR_LINK_SECONDS))


def _sensitive(limiter: RateLimiter, user: CurrentUser) -> None:
    limiter.check(ratelimit.SENSITIVE_PER_USER, str(user.id))


@router.get(
    "/me",
    summary="Your own profile",
    operation_id="getMe",
    responses=problem_responses(401),
)
async def get_me(user: SignedIn, session: Session, storage: AppStorage, response: Response) -> Me:
    response.headers["Cache-Control"] = "no-store"
    return await _answer(session, storage, user)


@router.patch(
    "/me",
    summary="Change your display name, bio, avatar or account language",
    description="Send only what changes. To change the avatar, `POST /me/avatar`, PUT the "
    "image to the returned URL, then send the `avatar_id` here; `null` removes it. "
    "422 for a word the filter refuses (D-054) or an avatar that is not a JPEG, PNG or "
    "WebP of at most 5 MB; 409 `avatar-not-uploaded` while the image is missing.",
    operation_id="updateMe",
    responses=problem_responses(401, 409, 422),
)
async def update_me(
    body: ProfileChanges,
    user: SignedIn,
    session: Session,
    storage: AppStorage,
    settings: AppSettings,
    response: Response,
) -> Me:
    changes = {name: getattr(body, name) for name in body.model_fields_set}
    result = await profile.update_profile(
        session, storage, user.id, changes, settings.comment_blocked_words
    )
    await session.commit()
    if result.replaced_avatar_key is not None:
        try:
            await asyncio.to_thread(storage.delete, result.replaced_avatar_key)
        except Exception:
            logger.exception("old avatar not deleted", user_id=str(user.id))
    response.headers["Cache-Control"] = "no-store"
    return await _answer(session, storage, user)


@router.post(
    "/me/avatar",
    summary="Get a presigned URL to upload a new avatar",
    description="PUT the image (JPEG, PNG or WebP, at most 5 MB) to `upload.url` with the "
    "given headers, then send `avatar_id` in `PATCH /me`. Nothing changes until then.",
    operation_id="startAvatarUpload",
    responses=problem_responses(401, 422),
)
async def start_avatar_upload(
    body: AvatarRequest, user: SignedIn, storage: AppStorage, settings: AppSettings
) -> AvatarUpload:
    avatar_id = profile.new_avatar_id()
    seconds = settings.upload_url_expires_seconds
    return AvatarUpload(
        avatar_id=avatar_id,
        upload=UploadTarget(
            url=storage.presign_put(
                avatar_key(str(user.id), avatar_id), body.content_type, expires=seconds
            ),
            headers={"Content-Type": body.content_type},
            expires_at=datetime.now(UTC) + timedelta(seconds=seconds),
        ),
    )


@router.post(
    "/me/email",
    status_code=202,
    summary="Ask to change your email address; a confirmation link goes to the new one",
    description="Needs your password. The account keeps its old address until the link is "
    "used (`POST /auth/email/confirm`). Answers 202 whether or not the new address is "
    "free. 403 `wrong-password`, or `password-required` for an account without a password.",
    operation_id="changeEmail",
    responses=problem_responses(401, 403, 422, 429),
)
async def change_email(
    body: EmailChangeRequest,
    user: SignedIn,
    tasks: BackgroundTasks,
    session: Session,
    limiter: Limiter,
    settings: AppSettings,
    mailer: Mailer,
    request_locale: RequestLocale,
) -> Accepted:
    _sensitive(limiter, user)
    email = await profile.request_email_change(
        session,
        user_id=user.id,
        password=body.password,
        new_email=body.new_email,
        web_url=settings.public_web_url,
        request_locale=request_locale,
    )
    send_later(tasks, mailer, email)
    return Accepted()


@router.post(
    "/me/password",
    summary="Change your password; every other sign-in ends",
    description="Needs the current password. Revokes all refresh tokens and returns new "
    "tokens for this client, as `POST /auth/login` does.",
    operation_id="changePassword",
    response_model_exclude_none=True,
    responses=problem_responses(401, 403, 422, 429, 503),
)
async def change_password(
    body: PasswordChangeRequest,
    user: SignedIn,
    request: Request,
    response: Response,
    session: Session,
    limiter: Limiter,
    signer: Signer,
) -> Tokens:
    _sensitive(limiter, user)
    issued = await service.change_password(
        session,
        signer,
        user_id=user.id,
        current_password=body.current_password,
        new_password=body.new_password,
    )
    return token_answer(request, response, issued)


@router.get(
    "/me/export",
    summary="Download your personal data as JSON",
    description="Your profile, accepted terms, track metadata, likes, playlists, follows, "
    "followers (ids only), blocks, comments, onboarding genres and reports. Not included: "
    "audio files and listening events (ADR 0059).",
    operation_id="exportMe",
    responses=problem_responses(401, 429),
)
async def export_me(
    user: SignedIn,
    session: Session,
    storage: AppStorage,
    limiter: Limiter,
    response: Response,
) -> DataExport:
    limiter.check(ratelimit.EXPORT_PER_USER, str(user.id))
    response.headers["Cache-Control"] = "no-store"
    response.headers["Content-Disposition"] = 'attachment; filename="watify-export.json"'
    return await build_export(session, storage, user.id)


@router.delete(
    "/me",
    status_code=202,
    summary="Delete your account and all your content",
    description="Needs your password. The account is closed at once (no sign-in, every "
    "token revoked, hidden from everyone) and the job `accounts.delete_account` then "
    "removes the data and the stored files for good. Deleting again changes nothing. "
    "403 `wrong-password`, or `password-required` for an account without a password: set "
    "one through 'forgot password' first. Banned accounts can delete too. The last active "
    "administrator must promote a replacement before deleting their account.",
    operation_id="deleteMe",
    responses=problem_responses(401, 403, 409, 429),
)
async def delete_me(
    body: DeleteAccountRequest,
    user: AccountOwner,
    request: Request,
    response: Response,
    session: Session,
    limiter: Limiter,
) -> DeletionScheduled:
    _sensitive(limiter, user)
    await deletion.request_deletion(session, user.id, password=body.password)
    await session.commit()
    if not is_android(request):
        response.delete_cookie(
            REFRESH_COOKIE, path=REFRESH_COOKIE_PATH, secure=True, httponly=True, samesite="strict"
        )
    return DeletionScheduled()


@router.get(
    "/account-deletion",
    summary="What account deletion does (public; the page Google Play asks for)",
    description="Static text for the public deletion page and the in-app screen: what is "
    "deleted, what is kept and for how long, and the steps. Deleting itself is "
    "`DELETE /me` after signing in.",
    operation_id="getAccountDeletionInfo",
)
async def account_deletion_info() -> AccountDeletionInfo:
    return AccountDeletionInfo(
        deleted=list(deletion.DELETED_DATA),
        kept=list(deletion.KEPT_DATA),
        steps=[
            "Sign in to your account (use 'forgot password' if you have no password).",
            "Choose 'Delete account' and enter your password.",
            "Your account closes at once and your data is deleted within minutes.",
        ],
        backup_retention_days=14,
    )
