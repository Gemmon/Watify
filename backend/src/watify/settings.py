"""Configuration, read only from environment variables (D-006).

No `.env` file is loaded here: the shell (`uv run --env-file`) and the hosts put variables into the
environment, so the same image behaves the same everywhere.
"""

import json
from functools import lru_cache
from pathlib import Path
from typing import Annotated, Literal, Self

from pydantic import Field, SecretStr, field_validator, model_validator
from pydantic_settings import BaseSettings, NoDecode, SettingsConfigDict

_DRIVER_PREFIXES = ("postgresql://", "postgres://")

# HS256 keys shorter than the 256-bit hash output weaken the signature (RFC 7518 § 3.2).
MIN_SIGNING_KEY_BYTES = 32


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=None, extra="ignore", frozen=True)

    environment: Literal["local", "test", "production"] = "local"
    release_sha: str = Field(default="dev", description="Commit SHA reported in X-Release")

    database_url: SecretStr = SecretStr("postgresql+psycopg://watify:watify@localhost:5432/watify")
    # Neon's direct (non-pooled) endpoint. The worker needs it for LISTEN/NOTIFY, which
    # Neon's PgBouncer pooler does not support (spike 001 § 5); unset = DATABASE_URL.
    database_url_unpooled: SecretStr | None = None
    readiness_timeout_seconds: float = Field(default=5.0, gt=0)

    log_level: Literal["DEBUG", "INFO", "WARNING", "ERROR"] = "INFO"
    log_format: Literal["json", "console"] = "json"

    # Object storage over the S3 API only (D-006, D-016): SeaweedFS locally and in CI,
    # Cloudflare R2 in production. The R2_ prefix is historical; any S3 endpoint works.
    r2_endpoint: str = "http://localhost:8333"
    r2_access_key_id: SecretStr = SecretStr("local-access-key")
    r2_secret_access_key: SecretStr = SecretStr("local-secret-key")
    r2_bucket: str = "watify-media"
    r2_region: str = Field(default="auto", description="R2 uses 'auto'; SeaweedFS accepts any")
    r2_addressing_style: Literal["path", "virtual"] = Field(
        default="path", description="'path' for SeaweedFS, 'virtual' for R2"
    )

    # Accounts (D-010, D-022). JWT_SIGNING_KEYS is a JSON map of key id to key; tokens are
    # signed with JWT_ACTIVE_KID (optional with one key) and verified with any listed key,
    # so keys rotate without signing anyone out (docs/operations/auth-keys.md).
    jwt_signing_keys: Annotated[dict[str, SecretStr], NoDecode] = Field(
        default_factory=dict[str, SecretStr]
    )
    jwt_active_kid: str | None = None
    # Shared with the Pages Function: X-Client-IP is trusted only with this secret (D-023).
    proxy_shared_secret: SecretStr | None = None
    # Sign-ups per client IP per hour (#14). Raised only for the CI end-to-end run, whose
    # browser tests all sign up from one address.
    register_per_ip_per_hour: int = Field(default=10, ge=1)
    # Email verifications per client IP per hour; raised only for the same CI run, where every
    # browser test that signs up also verifies from that one address.
    verify_per_ip_per_hour: int = Field(default=20, ge=1)
    # Where links in emails point: the web app serves /verify-email and /reset-password.
    # Google's web redirect URI is {PUBLIC_WEB_URL}/api/auth/google/callback.
    public_web_url: str = "http://localhost:5173"
    # Google sign-in (#15, D-010): on only when the web client id and secret are both set. The
    # Android app asks Credential Manager for an ID token with the web client id as its server
    # client id, so its tokens carry `aud` = the web client id and `azp` = the Android one.
    google_web_client_id: str | None = None
    google_web_client_secret: SecretStr | None = None
    google_android_client_id: str | None = None

    mail_backend: Literal["console", "smtp"] = "console"
    mail_from: str = "Watify <noreply@watify.local>"
    smtp_host: str | None = None
    smtp_port: int = Field(default=587, gt=0, lt=65536)
    smtp_user: str | None = None
    smtp_password: SecretStr | None = None
    smtp_security: Literal["starttls", "tls", "none"] = Field(
        default="starttls", description="'starttls' on 587, 'tls' on 465, 'none' for local relays"
    )

    # Job queue and worker (D-015, D-035). WORKER_WAKE_URL is the worker's base URL;
    # the API posts to {WORKER_WAKE_URL}/wake. Unset: no wake, the worker finds new jobs
    # through LISTEN/NOTIFY or its poll.
    worker_wake_url: str | None = None
    # Set on Fly: the worker exits after this many idle seconds. Unset: it stays on (VPS).
    worker_exit_when_idle_seconds: float | None = Field(default=None, gt=0)
    worker_port: int = Field(default=8080, ge=0, le=65535)
    # Shared secret of POST /internal/cron (X-Cron-Secret). Unset: every call is refused.
    cron_shared_secret: SecretStr | None = None

    # Uploads (D-017, D-037): tracks a user may create per rolling 24 hours, and how
    # long the presigned PUT of the original and the cover stays valid.
    upload_daily_quota: int = Field(default=20, ge=0)
    upload_url_expires_seconds: int = Field(default=900, gt=0, le=7 * 24 * 3600)

    # Comments (#21, D-054): words or phrases a comment may not contain (whole words, case and
    # accents ignored); COMMENT_BLOCKED_WORDS is a comma-separated list, empty = no filter.
    comment_blocked_words: Annotated[list[str], NoDecode] = Field(default_factory=list[str])

    # The analyzer version whose results are shown and indexed (D-033: configuration).
    active_analyzer_version: str = "1"
    # Where the analyzer's model files are (`python -m watify.analysis.models DIR` fills it);
    # the worker image bakes them into /models at build time (#11, D-045).
    analyzer_models_dir: Path = Path("/models")

    # More like this (#24, D-050): nearest neighbours fetched before MMR picks the answer,
    # the HNSW search breadth (`hnsw.ef_search`), and MMR's lambda (1 = nearest first,
    # lower = more variety).
    similar_candidates: int = Field(default=100, ge=1, le=1000)
    similar_ef_search: int = Field(default=100, ge=1, le=1000)
    similar_mmr_lambda: float = Field(default=0.7, ge=0.0, le=1.0)

    sentry_dsn: SecretStr | None = None
    sentry_traces_sample_rate: float = Field(default=0.0, ge=0.0, le=1.0)

    @field_validator("database_url", "database_url_unpooled", mode="before")
    @classmethod
    def _use_psycopg_driver(cls, value: object) -> object:
        """Accept the plain `postgresql://` URL Neon shows; SQLAlchemy needs `+psycopg`."""
        raw = value.get_secret_value() if isinstance(value, SecretStr) else value
        if isinstance(raw, str):
            for prefix in _DRIVER_PREFIXES:
                if raw.startswith(prefix):
                    return "postgresql+psycopg://" + raw.removeprefix(prefix)
        return value

    @field_validator("comment_blocked_words", mode="before")
    @classmethod
    def _split_words(cls, value: object) -> object:
        """A comma-separated list from the environment; blank entries are dropped."""
        if isinstance(value, str):
            return [part.strip() for part in value.split(",") if part.strip()]
        return value

    @field_validator("jwt_signing_keys", mode="before")
    @classmethod
    def _parse_signing_keys(cls, value: object) -> object:
        """JSON from the environment; empty means none."""
        if isinstance(value, str):
            return json.loads(value) if value.strip() else {}
        return value

    @field_validator(
        "database_url_unpooled",
        "worker_wake_url",
        "worker_exit_when_idle_seconds",
        "cron_shared_secret",
        "jwt_active_kid",
        "proxy_shared_secret",
        "smtp_host",
        "smtp_user",
        "smtp_password",
        "google_web_client_id",
        "google_web_client_secret",
        "google_android_client_id",
        mode="before",
    )
    @classmethod
    def _empty_is_unset(cls, value: object) -> object:
        """`NAME=` in an env file means unset, never an empty secret that would match."""
        raw = value.get_secret_value() if isinstance(value, SecretStr) else value
        return None if raw == "" else value

    @field_validator("public_web_url")
    @classmethod
    def _no_trailing_slash(cls, value: str) -> str:
        return value.rstrip("/")

    @model_validator(mode="after")
    def _check_auth_and_mail(self) -> Self:
        for kid, key in self.jwt_signing_keys.items():
            if len(key.get_secret_value().encode()) < MIN_SIGNING_KEY_BYTES:
                raise ValueError(
                    f"JWT_SIGNING_KEYS[{kid!r}] is shorter than {MIN_SIGNING_KEY_BYTES} bytes"
                )
        if self.jwt_active_kid is not None and self.jwt_active_kid not in self.jwt_signing_keys:
            raise ValueError("JWT_ACTIVE_KID names no key in JWT_SIGNING_KEYS")
        if self.jwt_active_kid is None and len(self.jwt_signing_keys) > 1:
            raise ValueError("JWT_ACTIVE_KID is required when JWT_SIGNING_KEYS has several keys")
        if self.mail_backend == "smtp" and not self.smtp_host:
            raise ValueError("MAIL_BACKEND=smtp needs SMTP_HOST")
        return self

    @property
    def google_enabled(self) -> bool:
        """Whether Google sign-in is configured: the web client id and its secret."""
        return self.google_web_client_id is not None and self.google_web_client_secret is not None

    @property
    def worker_database_url(self) -> SecretStr:
        """The URL the worker's queue connection uses: unpooled when set (LISTEN/NOTIFY)."""
        return self.database_url_unpooled or self.database_url


@lru_cache
def get_settings() -> Settings:
    return Settings()
