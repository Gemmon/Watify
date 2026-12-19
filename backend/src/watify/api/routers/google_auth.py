"""Sign in with Google (#15, D-010): the web's authorization-code flow and Android's ID token.

- `GET /auth/google`: whether Google sign-in is on, and the client id Android's Credential
  Manager asks for (client ids are public).
- `GET /auth/google/start` and `GET /auth/google/callback`: top-level browser navigations
  through the Pages proxy (`/api/auth/google/...`, D-023). Start keeps state, nonce, PKCE
  verifier and the page to return to in the `watify_google` cookie (HttpOnly, Secure,
  SameSite=Lax because Google's redirect back is cross-site, Path `/api/auth/google`, ten
  minutes) and sends the browser to Google. The callback swaps the code, checks the ID token,
  sets the refresh cookie as login does and returns to the page, adding
  `google=signed-in` or `google=new-account`. Every failure lands on
  `/login?google_error=<code>`; a problem+json body would be a dead end in a navigation.
- `POST /auth/google/token`: Android only (`X-Client: android`), the Credential Manager ID
  token in, tokens out as login answers Android, plus `new_account`.

A new account has accepted no terms: clients show the terms step on `new_account`, and posting
answers 403 `terms-not-accepted` until `POST /me/terms`.
"""

from typing import Annotated, Final, Literal

import structlog
from fastapi import APIRouter, Depends, Query, Request, Response
from fastapi.responses import RedirectResponse
from pydantic import BaseModel, Field
from sqlalchemy.ext.asyncio import AsyncSession

from watify.accounts import google, ratelimit, service
from watify.accounts.deps import get_rate_limiter, get_signer
from watify.accounts.locales import Locale, locale_from_accept_language
from watify.accounts.ratelimit import RateLimiter, client_ip
from watify.accounts.tokens import AccessTokenSigner
from watify.api.problems import PROBLEM_TYPE_BASE, ProblemError, problem_responses
from watify.api.routers.auth import (
    Tokens,
    check_client,
    is_android,
    set_refresh_cookie,
    token_answer,
)
from watify.db import get_session
from watify.settings import Settings

router = APIRouter(prefix="/auth/google", tags=["auth"])
logger = structlog.stdlib.get_logger("watify.accounts")

GOOGLE_TOKEN_INVALID: Final = PROBLEM_TYPE_BASE + "google-token-invalid"
GOOGLE_EMAIL_NOT_VERIFIED: Final = PROBLEM_TYPE_BASE + "google-email-not-verified"
GOOGLE_UNAVAILABLE: Final = PROBLEM_TYPE_BASE + "google-unavailable"

LOGIN_PAGE: Final = "/login"
NO_STORE: Final = {"Cache-Control": "no-store"}
# The config changes only with a deploy; a few minutes of caching spares the proxy.
CONFIG_CACHE: Final = "public, max-age=300"

# Codes in `/login?google_error=<code>`; the web shows a message per code.
type FlowError = Literal[
    "cancelled",
    "expired",
    "failed",
    "email_not_verified",
    "email_not_authoritative",
    "banned",
    "unavailable",
    "rate_limited",
]


class GoogleConfig(BaseModel):
    enabled: bool = Field(description="Whether this server offers Google sign-in")
    server_client_id: str | None = Field(
        description="The web client id: Android passes it to Credential Manager as the server "
        "client id. Null when Google sign-in is off."
    )


class GoogleTokenRequest(BaseModel):
    id_token: str = Field(
        min_length=1,
        max_length=google.MAX_ID_TOKEN_LENGTH,
        repr=False,
        description="The Google ID token from Credential Manager",
    )


class GoogleTokens(Tokens):
    new_account: bool = Field(
        description="True when this sign-in created the account: show the terms step, since "
        "posting needs the current terms accepted (`POST /me/terms`)."
    )


def _settings(request: Request) -> Settings:
    settings: Settings = request.app.state.settings
    return settings


def _google(request: Request) -> google.GoogleClient | None:
    client: google.GoogleClient | None = request.app.state.google
    return client


def _signer(request: Request) -> AccessTokenSigner | None:
    signer: AccessTokenSigner | None = request.app.state.access_tokens
    return signer


def _account_locale(request: Request) -> Locale | None:
    """The language a new account keeps: from Accept-Language, None when none was sent."""
    header = ",".join(request.headers.getlist("accept-language"))
    return locale_from_accept_language(header) if header.strip() else None


Session = Annotated[AsyncSession, Depends(get_session)]
Limiter = Annotated[RateLimiter, Depends(get_rate_limiter)]
AppSettings = Annotated[Settings, Depends(_settings)]
AccountLocale = Annotated[Locale | None, Depends(_account_locale)]


# Problems from `service.google_sign_in` the login page explains; any other is `failed`.
_FLOW_ERRORS: Final[dict[str, FlowError]] = {
    service.ACCOUNT_BANNED: "banned",
    service.GOOGLE_EMAIL_NOT_AUTHORITATIVE: "email_not_authoritative",
}


def _to_login(error: FlowError) -> RedirectResponse:
    return RedirectResponse(
        google.with_query(LOGIN_PAGE, google_error=error), status_code=302, headers=NO_STORE
    )


def _clear_flow_cookie(response: Response) -> None:
    response.delete_cookie(
        google.FLOW_COOKIE,
        path=google.FLOW_COOKIE_PATH,
        secure=True,
        httponly=True,
        samesite="lax",
    )


@router.get(
    "",
    summary="Whether Google sign-in is offered, and Android's server client id",
    description="Public. The web shows its Google button only when `enabled`; Android passes "
    "`server_client_id` to Credential Manager. Cacheable for five minutes.",
    operation_id="googleConfig",
)
async def google_config(request: Request, response: Response) -> GoogleConfig:
    client = _google(request)
    enabled = client is not None and _signer(request) is not None
    response.headers["Cache-Control"] = CONFIG_CACHE
    return GoogleConfig(
        enabled=enabled, server_client_id=client.web_client_id if client and enabled else None
    )


@router.get(
    "/start",
    status_code=302,
    response_class=RedirectResponse,
    summary="Start signing in with Google (a browser navigation)",
    description="Redirects (302) to Google's consent page and sets the short-lived "
    "`watify_google` cookie (state, nonce, PKCE verifier). `next` is the page to return to: "
    "a path on this site, anything else means `/`. When Google sign-in is off or the client "
    "address is rate-limited, redirects to `/login?google_error=unavailable` or "
    "`rate_limited` instead.",
    operation_id="googleStart",
    responses=problem_responses(422),
)
async def google_start(
    request: Request,
    limiter: Limiter,
    settings: AppSettings,
    next_page: Annotated[
        str | None, Query(alias="next", description="Path to return to after signing in")
    ] = None,
) -> RedirectResponse:
    client, signer = _google(request), _signer(request)
    if client is None or signer is None:
        return _to_login("unavailable")
    if limiter.hit(ratelimit.GOOGLE_START_PER_IP, client_ip(request, settings)) is not None:
        return _to_login("rate_limited")
    flow = google.new_flow(google.safe_next(next_page))
    response = RedirectResponse(
        client.authorize_url(redirect_uri=google.redirect_uri(settings), flow=flow),
        status_code=302,
        headers=NO_STORE,
    )
    response.set_cookie(
        google.FLOW_COOKIE,
        google.sign_flow(signer, flow),
        max_age=int(google.FLOW_TTL.total_seconds()),
        path=google.FLOW_COOKIE_PATH,
        secure=True,
        httponly=True,
        samesite="lax",
    )
    return response


async def _callback(
    request: Request,
    session: AsyncSession,
    limiter: RateLimiter,
    settings: Settings,
    locale: Locale | None,
    *,
    code: str | None,
    state: str | None,
    error: str | None,
) -> RedirectResponse:
    client, signer = _google(request), _signer(request)
    if client is None or signer is None:
        return _to_login("unavailable")
    if limiter.hit(ratelimit.GOOGLE_CALLBACK_PER_IP, client_ip(request, settings)) is not None:
        return _to_login("rate_limited")
    if error is not None:
        # Google's error code is logged only when it is one of its short ASCII codes.
        logger.info("google sign-in not completed", error=error[:40] if error.isascii() else "?")
        return _to_login("cancelled" if error == "access_denied" else "failed")
    try:
        flow = google.read_flow(signer, request.cookies.get(google.FLOW_COOKIE), state)
    except google.FlowCookieInvalid as exc:
        logger.info("google sign-in flow expired", reason=str(exc))
        return _to_login("expired")
    if not code:
        return _to_login("failed")
    try:
        id_token = await client.exchange_code(
            code, redirect_uri=google.redirect_uri(settings), code_verifier=flow.code_verifier
        )
        identity = await client.verify_id_token(
            id_token, audiences=client.web_audiences, nonce=flow.nonce
        )
    except google.GoogleEmailNotVerified:
        return _to_login("email_not_verified")
    except (google.GoogleTokenInvalid, google.GoogleUnavailable) as exc:
        logger.warning("google sign-in failed", reason=str(exc), kind=type(exc).__name__)
        return _to_login("failed")
    try:
        result = await service.google_sign_in(
            session,
            signer,
            subject=identity.subject,
            email=identity.email,
            hosted_domain=identity.hosted_domain,
            name=identity.name,
            locale=locale,
        )
    except ProblemError as exc:
        return _to_login(_FLOW_ERRORS.get(exc.type, "failed"))
    response = RedirectResponse(
        google.with_query(
            flow.next_path, google="new-account" if result.new_account else "signed-in"
        ),
        status_code=302,
        headers=NO_STORE,
    )
    set_refresh_cookie(response, result.issued.refresh_token)
    return response


@router.get(
    "/callback",
    status_code=302,
    response_class=RedirectResponse,
    summary="Google's redirect back after consent (a browser navigation)",
    description="Checks the `watify_google` cookie against `state`, swaps `code` for Google's "
    "ID token, signs in (linking an account with the same verified email, taking over one "
    "whose email was never confirmed, or creating one; matching by email only when Google "
    "runs the mailbox: Gmail, or a Workspace `hd` equal to the email's domain), sets the "
    "refresh cookie and redirects (302) to the page from `start` with `google=signed-in` or "
    "`google=new-account`. Failures redirect to `/login?google_error=` `cancelled`, "
    "`expired`, `failed`, `email_not_verified`, `email_not_authoritative`, `banned`, "
    "`unavailable` or `rate_limited`. The flow cookie is always cleared.",
    operation_id="googleCallback",
    responses=problem_responses(422),
)
async def google_callback(
    request: Request,
    session: Session,
    limiter: Limiter,
    settings: AppSettings,
    locale: AccountLocale,
    code: Annotated[str | None, Query(description="Google's authorization code")] = None,
    state: Annotated[str | None, Query(description="The state sent from start")] = None,
    error: Annotated[str | None, Query(description="Google's error code, if any")] = None,
) -> RedirectResponse:
    response = await _callback(
        request, session, limiter, settings, locale, code=code, state=state, error=error
    )
    _clear_flow_cookie(response)
    return response


@router.post(
    "/token",
    summary="Android: sign in with a Google ID token from Credential Manager",
    description="Needs `X-Client: android` (400 otherwise). The ID token must be Google's, "
    "for the web or the Android client id, with a verified email. Answers like login does for "
    "Android, plus `new_account`. Problems: 401 `google-token-invalid`, 403 "
    "`google-email-not-verified`, 403 `google-email-not-authoritative` (a Google identity "
    "not yet linked whose email Google does not run: not Gmail, and no Workspace `hd` equal "
    "to its domain; sign up or sign in with email and password), 403 `account-banned` (with "
    "`banned_until` and `reason`, as login), 409 while the account is being deleted, 429, "
    "503 `google-unavailable` when Google sign-in is off or Google cannot be reached.",
    operation_id="googleToken",
    response_model_exclude_none=True,
    responses=problem_responses(400, 401, 403, 409, 422, 429, 503),
    dependencies=[Depends(check_client)],
)
async def google_token(
    body: GoogleTokenRequest,
    request: Request,
    response: Response,
    session: Session,
    limiter: Limiter,
    settings: AppSettings,
    locale: AccountLocale,
) -> GoogleTokens:
    if not is_android(request):
        raise ProblemError(
            400, "This sign-in is for the Android app (X-Client: android).", headers=NO_STORE
        )
    try:
        limiter.check(ratelimit.GOOGLE_TOKEN_PER_IP, client_ip(request, settings))
    except ProblemError as exc:
        exc.headers.update(NO_STORE)
        raise
    client = _google(request)
    if client is None:
        raise _unavailable("Google sign-in is not offered by this server.")
    signer = get_signer(request)
    try:
        identity = await client.verify_id_token(body.id_token, audiences=client.android_audiences)
    except google.GoogleEmailNotVerified:
        raise ProblemError(
            403,
            "Google does not confirm this account's email address.",
            type_=GOOGLE_EMAIL_NOT_VERIFIED,
            title="Google email not verified",
            headers=NO_STORE,
        ) from None
    except google.GoogleTokenInvalid as exc:
        logger.info("google id token refused", reason=str(exc))
        raise ProblemError(
            401,
            "The Google sign-in is not valid. Try again.",
            type_=GOOGLE_TOKEN_INVALID,
            title="Google token invalid",
            headers=NO_STORE,
        ) from None
    except google.GoogleUnavailable as exc:
        logger.warning("google keys unavailable", reason=str(exc))
        raise _unavailable("Google cannot be reached right now. Try again later.") from None
    result = await service.google_sign_in(
        session,
        signer,
        subject=identity.subject,
        email=identity.email,
        hosted_domain=identity.hosted_domain,
        name=identity.name,
        locale=locale,
    )
    tokens = token_answer(request, response, result.issued)
    return GoogleTokens(**tokens.model_dump(), new_account=result.new_account)


def _unavailable(detail: str) -> ProblemError:
    return ProblemError(
        503,
        detail,
        type_=GOOGLE_UNAVAILABLE,
        title="Google sign-in unavailable",
        headers=NO_STORE,
    )
