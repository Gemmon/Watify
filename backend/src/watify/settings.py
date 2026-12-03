"""Configuration, read only from environment variables (D-006).

No `.env` file is loaded here: docker compose and the hosts put variables into the
environment, so the same image behaves the same everywhere.
"""

from functools import lru_cache
from typing import Literal

from pydantic import Field, SecretStr, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

_DRIVER_PREFIXES = ("postgresql://", "postgres://")


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=None, extra="ignore", frozen=True)

    environment: Literal["local", "test", "production"] = "local"
    release_sha: str = Field(default="dev", description="Commit SHA reported in X-Release")

    database_url: SecretStr = SecretStr("postgresql+psycopg://watify:watify@localhost:5432/watify")
    readiness_timeout_seconds: float = Field(default=5.0, gt=0)

    log_level: Literal["DEBUG", "INFO", "WARNING", "ERROR"] = "INFO"
    log_format: Literal["json", "console"] = "json"

    sentry_dsn: SecretStr | None = None
    sentry_traces_sample_rate: float = Field(default=0.0, ge=0.0, le=1.0)

    @field_validator("database_url", mode="before")
    @classmethod
    def _use_psycopg_driver(cls, value: object) -> object:
        """Accept the plain `postgresql://` URL Neon shows; SQLAlchemy needs `+psycopg`."""
        raw = value.get_secret_value() if isinstance(value, SecretStr) else value
        if isinstance(raw, str):
            for prefix in _DRIVER_PREFIXES:
                if raw.startswith(prefix):
                    return "postgresql+psycopg://" + raw.removeprefix(prefix)
        return value


@lru_cache
def get_settings() -> Settings:
    return Settings()
