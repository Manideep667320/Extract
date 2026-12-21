from collections.abc import AsyncIterator
from uuid import UUID

from sqlalchemy import text
from sqlalchemy.ext.asyncio import (
    AsyncEngine,
    AsyncSession,
    async_sessionmaker,
    create_async_engine,
)

from app.core.config import get_settings, normalize_asyncpg_url


def build_async_engine(raw_url: str | None = None) -> AsyncEngine:
    settings = get_settings()
    target_url, connect_args = normalize_asyncpg_url(raw_url or settings.database_url)
    engine_kwargs: dict = {
        "pool_pre_ping": True,
        "connect_args": connect_args,
    }
    if target_url.startswith("postgresql+asyncpg"):
        engine_kwargs["pool_size"] = 10
        engine_kwargs["max_overflow"] = 20
        engine_kwargs["pool_recycle"] = 300
    return create_async_engine(target_url, **engine_kwargs)


_engine: AsyncEngine | None = None
_session_factory: async_sessionmaker[AsyncSession] | None = None


def get_engine() -> AsyncEngine:
    global _engine
    if _engine is None:
        _engine = build_async_engine()
    return _engine


def get_session_factory() -> async_sessionmaker[AsyncSession]:
    global _session_factory
    if _session_factory is None:
        _session_factory = async_sessionmaker(
            bind=get_engine(),
            class_=AsyncSession,
            expire_on_commit=False,
        )
    return _session_factory


async def get_db_session() -> AsyncIterator[AsyncSession]:
    factory = get_session_factory()
    async with factory() as session:
        yield session


async def set_tenant_context(session: AsyncSession, user_id: UUID) -> None:
    """
    Binds app.current_user_id strictly to the current PostgreSQL transaction (is_local=true).
    Safe under PgBouncer/Neon transaction pooling; fails closed when unset.
    """
    bind = session.get_bind()
    if bind is not None and bind.dialect.name == "postgresql":
        await session.execute(
            text("SELECT set_config('app.current_user_id', :uid, true)"),
            {"uid": str(user_id)},
        )
