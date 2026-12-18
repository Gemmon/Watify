"""Email and password accounts (#14); Google sign-in (#15) is in `google_auth`.

Refresh tokens reach the two clients differently (D-022):

- Web: an HttpOnly, Secure, SameSite=Strict cookie scoped to `/api/auth` (the path the
  browser sees through the Pages proxy, D-023). The API reads the token only from that
  cookie and never puts it in a response body.
- Android (`X-Client: android`): the token only travels in JSON bodies and any cookie is
  ignored; an Android request that carries the refresh cookie is refused, so page scripts
  can never get a refresh token in a body.
"""

from datetime import datetime
from typing import Annotated, Final

import structlog
from fastapi import APIRouter, BackgroundTasks, Body, Depends, Request, Response
from pydantic import AfterValidator, BaseModel, EmailStr, Field, StringConstraints
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts import profile, ratelimit, service
from watify.accounts.deps import get_rate_limiter, get_signer
from watify.accounts.locales import Locale, locale_from_accept_language
from watify.accounts.passwords import (
    MAX_PASSWORD_LENGTH,
    MIN_PASSWORD_LENGTH,
    PASSWORD_RULES,
    check_new_password,
)
from watify.accounts.ratelimit import RateLimiter, client_ip
from watify.accounts.tokens import REFRESH_TOKEN_TTL, AccessTokenSigner
from watify.api.problems import ProblemError, problem_responses
from watify.db import get_session
from watify.mail import Email, MailSender
from watify.settings import Settings

router = APIRouter(prefix="/auth", tags=["auth"])
logger = structlog.stdlib.get_logger("watify.accounts")

REFRESH_COOKIE: Final = "watify_refresh"
REFRESH_COOKIE_PATH: Final = "/api/auth"
CLIENT_HEADER: Final = "x-client"
ANDROID: Final = "android"

Password = Annotated[
    str,
    Field(
        min_length=MIN_PASSWORD_LENGTH,
        max_length=MAX_PASSWORD_LENGTH,
        repr=False,
        description=f"A new password: {PASSWORD_RULES}.",
    ),
    AfterValidator(check_new_password),
]
DisplayName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=50)]
OpaqueToken = Annotated[str, Field(min_length=1, max_length=256)]

ACCEPTED_MESSAGE: Final = "If the address can be used, an email with the next step is on its way."


class RegisterRequest(BaseModel):
    email: EmailStr
    password: Password
    display_name: DisplayName
    locale: Locale | None = Field(default=None, description="Preferred account language")
    terms_version: str = Field(
        max_length=100,
        description="The terms version the user accepted; must be the current one "
        "(`GET /auth/terms`). Stored with the account.",
    )


class LoginRequest(BaseModel):
    email: EmailStr
    password: str = Field(max_length=MAX_PASSWORD_LENGTH, repr=False)


class EmailTokenRequest(BaseModel):
    token: OpaqueToken = Field(repr=False)


class ForgotPasswordRequest(BaseModel):
    email: EmailStr


class ResetPasswordRequest(BaseModel):
    token: OpaqueToken = Field(repr=False)
    password: Password


class RefreshRequest(BaseModel):
    refresh_token: OpaqueToken | None = Field(
        default=None,
        repr=False,
        description="Android only (`X-Client: android`); the web sends the cookie",
    )


class Accepted(BaseModel):
    message: str = ACCEPTED_MESSAGE


class Tokens(BaseModel):
    access_token: str
    token_type: str = "bearer"
    expires_in: int = Field(description="Seconds until the access token expires")
    refresh_token: str | None = Field(
        default=None,
        description="Android only. The web gets it as an HttpOnly cookie and never here.",
    )


class Terms(BaseModel):
    version: str
    published_at: datetime


def _settings(request: Request) -> Settings:
    settings: Settings = request.app.state.settings
    return settings


def _mailer(request: Request) -> MailSender:
    sender: MailSender = request.app.state.mail_sender
    return sender


def _request_locale(request: Request) -> Locale:
    return locale_from_accept_language(",".join(request.headers.getlist("accept-language")))


def is_android(request: Request) -> bool:
    return request.headers.get(CLIENT_HEADER, "").strip().lower() == ANDROID


def check_client(request: Request) -> None:
    """Refuse an Android request that carries the refresh cookie (D-022)."""
    if is_android(request) and REFRESH_COOKIE in request.cookies:
        raise ProblemError(
            400, "A request with X-Client: android must not carry the refresh cookie."
        )


def refresh_token_of(request: Request, body: RefreshRequest | None) -> str | None:
    if is_android(request):
        return body.refresh_token if body else None
    return request.cookies.get(REFRESH_COOKIE)


def set_refresh_cookie(response: Response, refresh_token: str) -> None:
    """The web's refresh cookie (D-022): HttpOnly, Secure, Strict, on the proxy's `/api/auth`."""
    response.set_cookie(
        REFRESH_COOKIE,
        refresh_token,
        max_age=int(REFRESH_TOKEN_TTL.total_seconds()),
        path=REFRESH_COOKIE_PATH,
        secure=True,
        httponly=True,
        samesite="strict",
    )


def token_answer(request: Request, response: Response, issued: service.IssuedTokens) -> Tokens:
    tokens = Tokens(access_token=issued.access_token, expires_in=issued.expires_in)
    if is_android(request):
        tokens.refresh_token = issued.refresh_token
    else:
        set_refresh_cookie(response, issued.refresh_token)
    response.headers["Cache-Control"] = "no-store"
    return tokens


async def send(sender: MailSender, email: Email) -> None:
    try:
        await sender.send(email)
    except Exception:
        # The answer is already sent; the user can ask again (sign up or forgot password).
        logger.exception("email not sent", subject=email.subject)


def send_later(tasks: BackgroundTasks, sender: MailSender, email: Email | None) -> None:
    """Send after the response, so mail latency never shows in the answer or its timing."""
    if email is not None:
        tasks.add_task(send, sender, email)


Session = Annotated[AsyncSession, Depends(get_session)]
Limiter = Annotated[RateLimiter, Depends(get_rate_limiter)]
Signer = Annotated[AccessTokenSigner, Depends(get_signer)]
AppSettings = Annotated[Settings, Depends(_settings)]
Mailer = Annotated[MailSender, Depends(_mailer)]
RequestLocale = Annotated[Locale, Depends(_request_locale)]


@router.get(
    "/terms",
    summary="Current terms of use version",
    operation_id="currentTerms",
    responses=problem_responses(404),
)
async def current_terms(session: Session) -> Terms:
    terms = await service.current_terms(session)
    if terms is None:
        raise ProblemError(404, "No terms version is published.")
    return Terms(version=terms.version, published_at=terms.published_at)


@router.post(
    "/register",
    status_code=202,
    summary="Create an account; a verification email follows",
    operation_id="register",
    responses=problem_responses(409, 422, 429),
)
async def register(
    body: RegisterRequest,
    request: Request,
    tasks: BackgroundTasks,
    session: Session,
    limiter: Limiter,
    settings: AppSettings,
    mailer: Mailer,
    request_locale: RequestLocale,
) -> Accepted:
    limiter.check(ratelimit.register_per_ip(settings), client_ip(request, settings))
    limiter.check(ratelimit.REGISTER_PER_EMAIL, body.email.lower())
    email = await service.register(
        session,
        email=body.email,
        password=body.password,
        display_name=body.display_name,
        terms_version=body.terms_version,
        web_url=settings.public_web_url,
        locale=body.locale,
        request_locale=request_locale,
    )
    send_later(tasks, mailer, email)
    return Accepted()


@router.post(
    "/verify",
    status_code=204,
    summary="Confirm an email address with the token from the verification link",
    operation_id="verifyEmail",
    responses=problem_responses(400, 422, 429),
)
async def verify(
    body: EmailTokenRequest,
    request: Request,
    session: Session,
    limiter: Limiter,
    settings: AppSettings,
) -> None:
    limiter.check(ratelimit.verify_per_ip(settings), client_ip(request, settings))
    await service.verify_email(session, body.token)


@router.post(
    "/login",
    summary="Sign in with email and password",
    description="After verifying the password, a restricted account receives 403 "
    "`account-banned` with `banned_until` (an ISO timestamp or null for a permanent ban) "
    "and `reason` (plain text or null). Expired suspensions lift automatically.",
    operation_id="login",
    response_model_exclude_none=True,
    responses=problem_responses(400, 401, 403, 422, 429, 503),
    dependencies=[Depends(check_client)],
)
async def login(
    body: LoginRequest,
    request: Request,
    response: Response,
    session: Session,
    limiter: Limiter,
    signer: Signer,
    settings: AppSettings,
) -> Tokens:
    limiter.check(ratelimit.LOGIN_PER_IP, client_ip(request, settings))
    limiter.check(ratelimit.LOGIN_PER_EMAIL, body.email.lower())
    issued = await service.login(session, signer, email=body.email, password=body.password)
    return token_answer(request, response, issued)


@router.post(
    "/refresh",
    summary="Swap a refresh token for a new access and refresh token",
    description="Each refresh token works once. Presenting a used one again signs out "
    "every session of that sign-in (the token family).",
    operation_id="refreshTokens",
    response_model_exclude_none=True,
    responses=problem_responses(400, 401, 429, 503),
    dependencies=[Depends(check_client)],
)
async def refresh(
    request: Request,
    response: Response,
    session: Session,
    limiter: Limiter,
    signer: Signer,
    settings: AppSettings,
    body: Annotated[RefreshRequest | None, Body()] = None,
) -> Tokens:
    limiter.check(ratelimit.REFRESH_PER_IP, client_ip(request, settings))
    token = refresh_token_of(request, body)
    if token is None:
        raise service.invalid_refresh_token()
    issued = await service.refresh(session, signer, token)
    return token_answer(request, response, issued)


@router.post(
    "/logout",
    status_code=204,
    summary="Sign out: revoke this sign-in's refresh tokens",
    operation_id="logout",
    responses=problem_responses(400),
    dependencies=[Depends(check_client)],
)
async def logout(
    request: Request,
    response: Response,
    session: Session,
    body: Annotated[RefreshRequest | None, Body()] = None,
) -> None:
    token = refresh_token_of(request, body)
    if token is not None:
        await service.logout(session, token)
    if not is_android(request):
        response.delete_cookie(
            REFRESH_COOKIE, path=REFRESH_COOKIE_PATH, secure=True, httponly=True, samesite="strict"
        )


@router.post(
    "/password/forgot",
    status_code=202,
    summary="Email a password reset link",
    operation_id="forgotPassword",
    responses=problem_responses(422, 429),
)
async def forgot_password(
    body: ForgotPasswordRequest,
    request: Request,
    tasks: BackgroundTasks,
    session: Session,
    limiter: Limiter,
    settings: AppSettings,
    mailer: Mailer,
    request_locale: RequestLocale,
) -> Accepted:
    limiter.check(ratelimit.FORGOT_PER_IP, client_ip(request, settings))
    limiter.check(ratelimit.FORGOT_PER_EMAIL, body.email.lower())
    email = await service.forgot_password(
        session, email=body.email, web_url=settings.public_web_url, request_locale=request_locale
    )
    send_later(tasks, mailer, email)
    return Accepted()


@router.post(
    "/password/reset",
    status_code=204,
    summary="Set a new password with the token from the reset link; signs out everywhere",
    operation_id="resetPassword",
    responses=problem_responses(400, 422, 429),
)
async def reset_password(
    body: ResetPasswordRequest,
    request: Request,
    session: Session,
    limiter: Limiter,
    settings: AppSettings,
) -> None:
    limiter.check(ratelimit.RESET_PER_IP, client_ip(request, settings))
    await service.reset_password(session, token=body.token, password=body.password)


@router.post(
    "/email/confirm",
    status_code=204,
    summary="Confirm a new email address with the token from the link sent to it",
    description="The account switches to the new address; a notice goes to the old one. "
    "The link works once and expires in 24 hours (see `POST /me/email`).",
    operation_id="confirmEmailChange",
    responses=problem_responses(400, 422, 429),
)
async def confirm_email_change(
    body: EmailTokenRequest,
    request: Request,
    tasks: BackgroundTasks,
    session: Session,
    limiter: Limiter,
    settings: AppSettings,
    mailer: Mailer,
    request_locale: RequestLocale,
) -> None:
    limiter.check(ratelimit.verify_per_ip(settings), client_ip(request, settings))
    notice = await profile.confirm_email_change(session, body.token, request_locale=request_locale)
    send_later(tasks, mailer, notice)
