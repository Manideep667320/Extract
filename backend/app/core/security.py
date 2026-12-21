import logging
from dataclasses import dataclass
from functools import lru_cache
from typing import Any, Protocol
from uuid import UUID

import firebase_admin
from fastapi import Depends, Header, HTTPException, Request, status
from firebase_admin import auth as firebase_auth
from firebase_admin import credentials
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import get_settings
from app.core.database import get_db_session, set_tenant_context
from app.db.models import User, UserDevice, utcnow

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class VerifiedClaims:
    firebase_uid: str
    email: str | None = None
    display_name: str | None = None


class TokenVerifier(Protocol):
    def verify_id_token(self, token: str) -> VerifiedClaims:
        ...


class FirebaseTokenVerifier:
    """Verifies Firebase ID tokens server-side using Firebase Admin SDK."""

    def __init__(self, check_revoked: bool = True) -> None:
        self._check_revoked = check_revoked
        self._ensure_initialized()

    @staticmethod
    def _ensure_initialized() -> None:
        if firebase_admin._apps:
            return
        settings = get_settings()
        options: dict[str, Any] = {}
        if settings.firebase_project_id:
            options["projectId"] = settings.firebase_project_id
        if settings.firebase_credentials_path:
            cred = credentials.Certificate(settings.firebase_credentials_path)
            firebase_admin.initialize_app(cred, options or None)
        else:
            firebase_admin.initialize_app(options=options or None)

    def verify_id_token(self, token: str) -> VerifiedClaims:
        try:
            decoded = firebase_auth.verify_id_token(token, check_revoked=self._check_revoked)
        except firebase_auth.RevokedIdTokenError as exc:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail={"code": "TOKEN_REVOKED", "message": "Firebase ID token has been revoked."},
            ) from exc
        except firebase_auth.ExpiredIdTokenError as exc:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail={"code": "TOKEN_EXPIRED", "message": "Firebase ID token has expired."},
            ) from exc
        except Exception as exc:
            logger.warning("Firebase token verification failed: %s", exc.__class__.__name__)
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail={"code": "INVALID_TOKEN", "message": "Invalid authentication token."},
            ) from exc

        uid = decoded.get("uid") or decoded.get("sub")
        if not uid:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail={"code": "INVALID_TOKEN", "message": "Token missing verified subject."},
            )
        return VerifiedClaims(
            firebase_uid=str(uid),
            email=decoded.get("email"),
            display_name=decoded.get("name"),
        )


@lru_cache(maxsize=1)
def get_token_verifier() -> TokenVerifier:
    settings = get_settings()
    return FirebaseTokenVerifier(check_revoked=settings.firebase_check_revoked)


def extract_bearer_token(authorization: str | None) -> str:
    if not authorization:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail={"code": "MISSING_AUTH", "message": "Missing Authorization Bearer header."},
        )
    parts = authorization.split(" ", 1)
    if len(parts) != 2 or parts[0].lower() != "bearer" or not parts[1].strip():
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail={"code": "INVALID_AUTH_HEADER", "message": "Invalid Authorization header format."},
        )
    return parts[1].strip()


@dataclass
class TenantContext:
    user: User
    session: AsyncSession
    device: UserDevice | None = None


async def _resolve_user(session: AsyncSession, claims: VerifiedClaims) -> User:
    stmt = select(User).where(User.firebase_uid == claims.firebase_uid)
    user = (await session.execute(stmt)).scalar_one_or_none()
    if user is None:
        user = User(
            firebase_uid=claims.firebase_uid,
            email=claims.email,
            display_name=claims.display_name,
            status="ACTIVE",
        )
        session.add(user)
        await session.flush()
    else:
        changed = False
        if claims.email and user.email != claims.email:
            user.email = claims.email
            changed = True
        if claims.display_name and user.display_name != claims.display_name:
            user.display_name = claims.display_name
            changed = True
        if changed:
            await session.flush()

    if user.status != "ACTIVE":
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail={"code": "ACCOUNT_INACTIVE", "message": "User account is not active."},
        )
    return user


async def get_tenant_context(
    request: Request,
    authorization: str | None = Header(default=None),
    session: AsyncSession = Depends(get_db_session),
    verifier: TokenVerifier = Depends(get_token_verifier),
):
    token = extract_bearer_token(authorization)
    claims = verifier.verify_id_token(token)

    async with session.begin():
        user = await _resolve_user(session, claims)
        await set_tenant_context(session, user.id)
        request.state.user_id = str(user.id)
        yield TenantContext(user=user, session=session)


async def get_device_tenant_context(
    request: Request,
    x_device_id: str | None = Header(default=None, alias="X-Device-Id"),
    authorization: str | None = Header(default=None),
    session: AsyncSession = Depends(get_db_session),
    verifier: TokenVerifier = Depends(get_token_verifier),
):
    if not x_device_id:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail={"code": "MISSING_DEVICE_ID", "message": "X-Device-Id header is required."},
        )
    try:
        device_uuid = UUID(x_device_id)
    except ValueError as exc:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail={"code": "INVALID_DEVICE_ID", "message": "X-Device-Id must be a valid UUID."},
        ) from exc

    token = extract_bearer_token(authorization)
    claims = verifier.verify_id_token(token)

    async with session.begin():
        user = await _resolve_user(session, claims)
        await set_tenant_context(session, user.id)
        request.state.user_id = str(user.id)
        request.state.device_id = str(device_uuid)

        device_stmt = select(UserDevice).where(
            UserDevice.user_id == user.id,
            UserDevice.client_device_id == device_uuid,
        )
        device = (await session.execute(device_stmt)).scalar_one_or_none()
        if device is None:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail={
                    "code": "DEVICE_NOT_REGISTERED",
                    "message": "Device must be registered via PUT /api/v1/devices/me before syncing.",
                },
            )
        if device.is_revoked:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail={"code": "DEVICE_REVOKED", "message": "This device has been revoked."},
            )
        device.last_seen_at = utcnow()
        yield TenantContext(user=user, session=session, device=device)
