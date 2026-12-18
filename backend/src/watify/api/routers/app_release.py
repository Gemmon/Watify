"""The Android app's latest release and its download (D-096, the plan's § 6).

Public: no account is needed. The manifest is read through `Storage` from the private bucket
and kept in this process for a minute; every answer carries a fresh presigned link, which is a
credential: `Cache-Control: no-store`, and it is never logged.
"""

import asyncio
import time
from datetime import UTC, datetime, timedelta
from typing import Annotated, Final

import structlog
from botocore.exceptions import BotoCoreError, ClientError
from fastapi import APIRouter, Depends, Request, Response
from fastapi.responses import RedirectResponse
from pydantic import BaseModel, Field

from watify import app_release
from watify.accounts import ratelimit
from watify.accounts.deps import get_rate_limiter
from watify.accounts.ratelimit import RateLimiter, client_ip
from watify.api.problems import PROBLEM_TYPE_BASE, ProblemError, problem_responses
from watify.api.routers.tracks import AppSettings, AppStorage

router = APIRouter(tags=["app"])
logger = structlog.stdlib.get_logger("watify.api")

# The manifest changes once per release, so a minute of staleness costs nothing.
MANIFEST_CACHE_SECONDS: Final = 60.0
# Like a stream URL (D-018): long enough for a slow download to start.
DOWNLOAD_URL_SECONDS: Final = 3600
NO_ANDROID_RELEASE: Final = PROBLEM_TYPE_BASE + "no-android-release"
NO_STORE: Final = {"Cache-Control": "no-store"}

# A cached outcome: the manifest, None for "no release yet", or the reason it is broken.
type _Outcome = app_release.Manifest | app_release.BrokenManifest | None
Limiter = Annotated[RateLimiter, Depends(get_rate_limiter)]


def cache_clock() -> float:
    """Seconds on a monotonic clock; tests replace it."""
    return time.monotonic()


class AndroidRelease(BaseModel):
    """The latest Android release and a link to download it."""

    version_code: int = Field(description="Compare with the installed app's versionCode")
    version_name: str = Field(description="As shown to people, for example 1.2.3")
    min_sdk: int = Field(description="The oldest Android API level it installs on")
    size_bytes: int = Field(description="Size of the APK")
    sha256: str = Field(description="SHA-256 of the APK, lowercase hex")
    signing_cert_sha256: str = Field(
        description="SHA-256 fingerprint of the signing certificate, colon-separated hex"
    )
    released_at: datetime
    notes: str = Field(description="Release notes in English; may be empty")
    download_url: str = Field(
        description="Presigned GET URL of the APK; a credential, do not store or share it"
    )
    download_expires_at: datetime = Field(description="When `download_url` stops working")


def _check_limit(request: Request, limiter: RateLimiter, settings: AppSettings) -> None:
    try:
        limiter.check(ratelimit.ANDROID_RELEASE_PER_IP, client_ip(request, settings))
    except ProblemError as error:
        error.headers.update(NO_STORE)
        raise


async def _current(request: Request, storage: AppStorage) -> app_release.Manifest:
    """The cached manifest, or the problem that stands for its absence."""
    cached: tuple[float, _Outcome] | None = request.app.state.android_release_cache
    if cached is not None and cached[0] > cache_clock():
        outcome = cached[1]
    else:
        try:
            outcome = await asyncio.to_thread(app_release.read_manifest, storage)
        except app_release.BrokenManifest as error:
            # The reason names fields, never the content.
            logger.error("android release manifest is broken", reason=str(error))
            outcome = error
        except (BotoCoreError, ClientError) as error:
            # Not cached: storage may answer again on the next request.
            logger.warning("android release manifest not read", error=type(error).__name__)
            raise ProblemError(
                503, "The Android release cannot be read right now.", headers=NO_STORE
            ) from None
        request.app.state.android_release_cache = (
            cache_clock() + MANIFEST_CACHE_SECONDS,
            outcome,
        )
    if outcome is None:
        raise ProblemError(
            404,
            "No Android release has been published yet.",
            type_=NO_ANDROID_RELEASE,
            title="No Android release",
            headers=NO_STORE,
        )
    if isinstance(outcome, app_release.BrokenManifest):
        raise ProblemError(503, "The Android release cannot be read right now.", headers=NO_STORE)
    return outcome


@router.get(
    "/app/android",
    summary="The latest Android release",
    description="Public, no account needed. The version, size, SHA-256 and signing "
    "certificate fingerprint of the latest APK, with a presigned `download_url` valid for an "
    "hour. 404 `no-android-release` before the first release. The release information is "
    "cached for a minute; rate-limited per client address.",
    operation_id="getAndroidRelease",
    responses=problem_responses(404, 429, 503),
)
async def get_android_release(
    request: Request,
    response: Response,
    storage: AppStorage,
    settings: AppSettings,
    limiter: Limiter,
) -> AndroidRelease:
    _check_limit(request, limiter, settings)
    manifest = await _current(request, storage)
    response.headers.update(NO_STORE)
    expires_at = datetime.now(UTC) + timedelta(seconds=DOWNLOAD_URL_SECONDS)
    return AndroidRelease(
        version_code=manifest.version_code,
        version_name=manifest.version_name,
        min_sdk=manifest.min_sdk,
        size_bytes=manifest.size_bytes,
        sha256=manifest.sha256,
        signing_cert_sha256=manifest.signing_cert_sha256,
        released_at=manifest.released_at,
        notes=manifest.notes,
        download_url=storage.presign_get(manifest.apk_key, expires=DOWNLOAD_URL_SECONDS),
        download_expires_at=expires_at,
    )


@router.get(
    "/app/android/apk",
    status_code=302,
    response_class=RedirectResponse,
    summary="Download the latest Android APK",
    description="Public, no account needed. Redirects (302) to a fresh presigned URL of the "
    "latest APK, so this path is a stable link to open in a browser or to share. 404 "
    "`no-android-release` before the first release; rate-limited per client address.",
    operation_id="downloadAndroidApk",
    responses=problem_responses(404, 429, 503),
)
async def download_android_apk(
    request: Request, storage: AppStorage, settings: AppSettings, limiter: Limiter
) -> RedirectResponse:
    _check_limit(request, limiter, settings)
    manifest = await _current(request, storage)
    url = storage.presign_get(manifest.apk_key, expires=DOWNLOAD_URL_SECONDS)
    return RedirectResponse(url, status_code=302, headers=NO_STORE)
