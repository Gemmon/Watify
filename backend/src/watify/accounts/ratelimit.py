"""In-process rate limits for auth endpoints, keyed by client IP and by email (plan.md § 2, § 6).

One API machine serves the free phase, so counters live in memory (no Redis): a fixed
window per (rule, key). A restart forgets them, which only ever errs towards allowing.
Revisit on the VPS if the API runs more than one process.

The client IP is the socket peer, unless the request carries `X-Proxy-Secret` equal to
`PROXY_SHARED_SECRET` (constant-time compare): then `X-Client-IP`, which the Pages Function
sets from `CF-Connecting-IP` (D-023), is trusted.
"""

import hmac
import ipaddress
import math
import threading
import time
from collections.abc import Callable
from dataclasses import dataclass
from typing import Final

from fastapi import Request

from watify.api.problems import ProblemError
from watify.settings import Settings

CLIENT_IP_HEADER: Final = "x-client-ip"
PROXY_SECRET_HEADER: Final = "x-proxy-secret"

# Sweep expired windows once the table holds this many keys, so memory stays bounded.
_SWEEP_AT: Final = 10_000


@dataclass(frozen=True)
class Limit:
    name: str
    count: int
    window_seconds: int


# Per IP limits leave room for a household or office behind one address; per email limits
# stop guessing against one account from many addresses.
REGISTER_PER_IP = Limit("register-ip", 10, 3600)  # count from REGISTER_PER_IP_PER_HOUR
REGISTER_PER_EMAIL = Limit("register-email", 3, 3600)
VERIFY_PER_IP = Limit("verify-ip", 20, 3600)  # count from VERIFY_PER_IP_PER_HOUR
LOGIN_PER_IP = Limit("login-ip", 30, 900)
LOGIN_PER_EMAIL = Limit("login-email", 10, 900)
REFRESH_PER_IP = Limit("refresh-ip", 120, 900)
FORGOT_PER_IP = Limit("forgot-ip", 5, 3600)
FORGOT_PER_EMAIL = Limit("forgot-email", 3, 3600)
RESET_PER_IP = Limit("reset-ip", 10, 3600)
# Google sign-in (#15): each step costs a call to Google, so the same room as login.
GOOGLE_START_PER_IP = Limit("google-start-ip", 30, 900)
GOOGLE_CALLBACK_PER_IP = Limit("google-callback-ip", 30, 900)
GOOGLE_TOKEN_PER_IP = Limit("google-token-ip", 30, 900)
# Per signed-in user (#16): guessing the password through a stolen access token, and the
# export, which reads many tables.
SENSITIVE_PER_USER = Limit("sensitive-user", 10, 900)
EXPORT_PER_USER = Limit("export-user", 5, 3600)
# Links for parts (D-076): each call asks storage what has arrived. An upload needs one call
# per 15 minutes and one per retry, so this leaves room for a day's 20 uploads at once.
UPLOAD_PARTS_PER_USER = Limit("upload-parts-user", 120, 900)
# The latest Android release and its download (D-096), both public: the /download page asks
# once per visit and the app at most once a day, so a household stays far below this.
ANDROID_RELEASE_PER_IP = Limit("android-release-ip", 60, 3600)


class RateLimiter:
    """Fixed-window counters in memory, safe to share between threads."""

    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        self._clock = clock
        # (rule, key) -> (window start, count, window length)
        self._windows: dict[tuple[str, str], tuple[float, int, int]] = {}
        self._lock = threading.Lock()

    def hit(self, limit: Limit, key: str) -> float | None:
        """Count one request; returns None if allowed, else seconds until it is allowed."""
        now = self._clock()
        with self._lock:
            if len(self._windows) >= _SWEEP_AT:
                self._sweep(now)
            start, count, _ = self._windows.get((limit.name, key), (now, 0, 0))
            if now - start >= limit.window_seconds:
                start, count = now, 0
            if count >= limit.count:
                return limit.window_seconds - (now - start)
            self._windows[(limit.name, key)] = (start, count + 1, limit.window_seconds)
            return None

    def check(self, limit: Limit, key: str) -> None:
        """Count one request or raise a 429 problem with Retry-After."""
        retry_after = self.hit(limit, key)
        if retry_after is not None:
            raise ProblemError(
                429,
                "Too many attempts. Try again later.",
                headers={"Retry-After": str(max(1, math.ceil(retry_after)))},
            )

    def _sweep(self, now: float) -> None:
        self._windows = {
            key: (start, count, window)
            for key, (start, count, window) in self._windows.items()
            if now - start < window
        }


def client_ip(request: Request, settings: Settings) -> str:
    """The address rate limits count against (see module docstring)."""
    secret = settings.proxy_shared_secret
    sent_secret = request.headers.get(PROXY_SECRET_HEADER)
    forwarded = request.headers.get(CLIENT_IP_HEADER)
    if (
        secret is not None
        and secret.get_secret_value()
        and sent_secret is not None
        and forwarded is not None
        and hmac.compare_digest(sent_secret.encode(), secret.get_secret_value().encode())
    ):
        try:
            return str(ipaddress.ip_address(forwarded.strip()))
        except ValueError:
            pass
    return request.client.host if request.client else "unknown"


def register_per_ip(settings: Settings) -> Limit:
    """`REGISTER_PER_IP` with the count of `REGISTER_PER_IP_PER_HOUR`."""
    return Limit(
        REGISTER_PER_IP.name, settings.register_per_ip_per_hour, REGISTER_PER_IP.window_seconds
    )


def verify_per_ip(settings: Settings) -> Limit:
    """`VERIFY_PER_IP` with the count of `VERIFY_PER_IP_PER_HOUR`."""
    return Limit(VERIFY_PER_IP.name, settings.verify_per_ip_per_hour, VERIFY_PER_IP.window_seconds)
