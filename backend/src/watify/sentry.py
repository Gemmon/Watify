"""Sentry error reporting, on only when SENTRY_DSN is set (D-028)."""

from typing import TYPE_CHECKING

import sentry_sdk

from watify.settings import Settings

if TYPE_CHECKING:
    from sentry_sdk._types import DataCollectionUserOptions

# PII stays out of Sentry (D-028): no user identity, cookies, request bodies, query
# strings (they may hold presigned URLs or tokens), local variables or SQL values.
# Request headers keep the SDK's denylist (Authorization, Proxy-Authorization, X-Api-Key,
# X-Forwarded-For, X-Real-Ip); cookies are off above.
DATA_COLLECTION: DataCollectionUserOptions = {
    "user_info": False,
    "cookies": {"mode": "off"},
    "http_bodies": [],
    "url_query_params": {"mode": "off"},
    "stack_frame_variables": False,
    "database_query_data": False,
}


def init_sentry(settings: Settings) -> bool:
    if settings.sentry_dsn is None or not settings.sentry_dsn.get_secret_value():
        return False
    sentry_sdk.init(
        dsn=settings.sentry_dsn.get_secret_value(),
        release=settings.release_sha,
        environment=settings.environment,
        data_collection=DATA_COLLECTION,
        traces_sample_rate=settings.sentry_traces_sample_rate,
    )
    return True
