from functools import lru_cache
from typing import Any
from urllib.parse import parse_qsl, urlencode, urlparse, urlunparse

from pydantic_settings import BaseSettings, SettingsConfigDict


def normalize_asyncpg_url(raw_url: str) -> tuple[str, dict[str, Any]]:
    """
    Normalizes a PostgreSQL/Neon connection URL for SQLAlchemy asyncpg.
    - Converts postgres:// or postgresql:// to postgresql+asyncpg://
    - Strips psycopg/libpq query parameters unsupported by asyncpg (sslmode, channel_binding)
    - Enables SSL and disables prepared statement cache (statement_cache_size=0) for Neon PgBouncer
    """
    if raw_url.startswith("sqlite"):
        return raw_url, {}

    parsed = urlparse(raw_url)
    scheme = parsed.scheme.lower()
    if scheme in ("postgres", "postgresql", "postgresql+psycopg", "postgresql+psycopg2"):
        scheme = "postgresql+asyncpg"

    query_pairs = dict(parse_qsl(parsed.query, keep_blank_values=True))
    sslmode = query_pairs.pop("sslmode", "").lower()
    ssl_param = query_pairs.pop("ssl", "").lower()
    query_pairs.pop("channel_binding", None)

    host = (parsed.hostname or "").lower()
    is_neon = "neon.tech" in host
    is_pooler = "-pooler" in host or is_neon

    connect_args: dict[str, Any] = {}
    if sslmode in ("require", "verify-ca", "verify-full") or ssl_param == "require" or is_neon:
        connect_args["ssl"] = "require"
    if is_pooler:
        connect_args["statement_cache_size"] = 0

    rebuilt = urlunparse(
        (
            scheme,
            parsed.netloc,
            parsed.path,
            parsed.params,
            urlencode(query_pairs),
            parsed.fragment,
        )
    )
    return rebuilt, connect_args


def normalize_sync_psycopg_url(raw_url: str) -> str:
    """Normalizes a PostgreSQL URL for synchronous Alembic migrations using psycopg v3."""
    if raw_url.startswith("sqlite"):
        return raw_url
    parsed = urlparse(raw_url)
    scheme = parsed.scheme.lower()
    if scheme in ("postgres", "postgresql", "postgresql+asyncpg", "postgresql+psycopg2"):
        scheme = "postgresql+psycopg"
    return urlunparse((scheme, parsed.netloc, parsed.path, parsed.params, parsed.query, parsed.fragment))


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=(".env", "../.env"),
        env_file_encoding="utf-8",
        extra="ignore",
    )

    app_env: str = "development"
    log_level: str = "INFO"
    api_host: str = "0.0.0.0"
    api_port: int = 8000
    cors_allow_origins: str = "http://localhost:3000"

    # Database (Neon pooled runtime URL + unpooled direct URL for Alembic)
    database_url: str = "sqlite+aiosqlite:///./extract_dev.db"
    direct_database_url: str | None = None
    dispatcher_database_url: str | None = None

    # Redis
    redis_url: str = "redis://localhost:6379/0"

    # Firebase Auth
    firebase_project_id: str | None = None
    firebase_credentials_path: str | None = None
    firebase_check_revoked: bool = True

    # Guardrails & Rate Limits
    max_request_body_bytes: int = 1_048_576  # 1 MB
    max_batch_size: int = 100
    max_message_length: int = 16_384
    rate_limit_sync_per_min: int = 60
    rate_limit_read_per_min: int = 30

    # Adaptive Outbox Sweeper & Free-Tier Inline Fallback
    outbox_min_poll_seconds: float = 2.0
    outbox_max_poll_seconds: float = 120.0
    outbox_batch_size: int = 100
    outbox_inline_processing: bool = False

    # LLM provider & token/cost controls (Step 6 — backend only, NEVER in APK)
    llm_provider: str = "openrouter"
    llm_model_id: str = "google/gemini-2.0-flash-001"
    openrouter_api_key: str | None = None
    gemini_api_key: str | None = None
    openai_api_key: str | None = None
    llm_timeout_seconds: float = 30.0
    llm_max_retries: int = 2
    llm_input_cost_per_1m_usd: float = 0.10
    llm_output_cost_per_1m_usd: float = 0.40
    openrouter_site_url: str = "https://extract.local"
    openrouter_app_name: str = "Extract"

    @property
    def cors_origins_list(self) -> list[str]:
        return [o.strip() for o in self.cors_allow_origins.split(",") if o.strip()]


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    return Settings()
