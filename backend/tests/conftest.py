from collections.abc import AsyncIterator
from typing import ClassVar
from unittest.mock import patch

import pytest
from fastapi import HTTPException, status
from httpx import ASGITransport, AsyncClient
from sqlalchemy import event
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.core.database import get_db_session
from app.core.rate_limit import InMemoryRateLimiter, get_rate_limiter
from app.core.security import VerifiedClaims, get_token_verifier
from app.db.base import Base
from app.main import create_app


class FakeTokenVerifier:
    TOKENS: ClassVar[dict[str, VerifiedClaims]] = {
        "token-user-a": VerifiedClaims(firebase_uid="firebase-uid-a", email="alice@example.com", display_name="Alice"),
        "token-user-b": VerifiedClaims(firebase_uid="firebase-uid-b", email="bob@example.com", display_name="Bob"),
    }

    def verify_id_token(self, token: str) -> VerifiedClaims:
        if token == "token-revoked":
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail={"code": "TOKEN_REVOKED", "message": "Firebase ID token has been revoked."},
            )
        claims = self.TOKENS.get(token)
        if claims is None:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail={"code": "INVALID_TOKEN", "message": "Invalid authentication token."},
            )
        return claims


@pytest.fixture
async def db_session_factory(tmp_path):
    db_file = tmp_path / "test_extract.db"
    engine = create_async_engine(f"sqlite+aiosqlite:///{db_file.as_posix()}", future=True)

    @event.listens_for(engine.sync_engine, "connect")
    def _enable_sqlite_fk(dbapi_conn, _connection_record):
        cursor = dbapi_conn.cursor()
        cursor.execute("PRAGMA foreign_keys=ON;")
        cursor.close()

    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    factory = async_sessionmaker(bind=engine, class_=AsyncSession, expire_on_commit=False)
    try:
        yield factory
    finally:
        await engine.dispose()


@pytest.fixture
async def client(db_session_factory) -> AsyncIterator[AsyncClient]:
    app = create_app()
    rate_limiter = InMemoryRateLimiter()
    verifier = FakeTokenVerifier()

    async def _override_db():
        async with db_session_factory() as session:
            yield session

    app.dependency_overrides[get_db_session] = _override_db
    app.dependency_overrides[get_token_verifier] = lambda: verifier
    app.dependency_overrides[get_rate_limiter] = lambda: rate_limiter

    # Patch background fast-path outbox dispatch so API tests don't require live Redis
    with (
        patch("app.modules.ingestion.router.dispatch_fast_path", return_value=0),
        patch("app.modules.sources.router.dispatch_fast_path", return_value=0),
    ):
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://testserver") as ac:
            yield ac
