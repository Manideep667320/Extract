import logging
from hashlib import sha256
from uuid import UUID

from fastapi import HTTPException, status
from firebase_admin import auth as firebase_auth
from sqlalchemy import delete, func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.db.models import (
    AuditLog,
    KnowledgeItem,
    Message,
    Source,
    User,
    UserDevice,
    utcnow,
)
from app.modules.identity.schemas import (
    AccountDeletionResponse,
    RegisterDeviceRequest,
)

logger = logging.getLogger(__name__)


async def register_or_update_device(
    session: AsyncSession,
    user: User,
    payload: RegisterDeviceRequest,
) -> UserDevice:
    stmt = select(UserDevice).where(
        UserDevice.user_id == user.id,
        UserDevice.client_device_id == payload.client_device_id,
    )
    device = (await session.execute(stmt)).scalar_one_or_none()
    if device is None:
        device = UserDevice(
            user_id=user.id,
            client_device_id=payload.client_device_id,
            device_name=payload.device_name,
            os_version=payload.os_version,
            app_version=payload.app_version,
            fcm_token=payload.fcm_token,
            is_revoked=False,
            last_seen_at=utcnow(),
        )
        session.add(device)
        await session.flush()
        return device

    if device.is_revoked:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail={"code": "DEVICE_REVOKED", "message": "Revoked device cannot re-register."},
        )

    device.device_name = payload.device_name or device.device_name
    device.os_version = payload.os_version or device.os_version
    device.app_version = payload.app_version or device.app_version
    if payload.fcm_token is not None:
        device.fcm_token = payload.fcm_token
    device.last_seen_at = utcnow()
    await session.flush()
    return device


async def list_user_devices(session: AsyncSession, user_id: UUID) -> list[UserDevice]:
    stmt = select(UserDevice).where(UserDevice.user_id == user_id).order_by(UserDevice.last_seen_at.desc())
    return list((await session.execute(stmt)).scalars().all())


async def revoke_user_device(session: AsyncSession, user_id: UUID, device_id: UUID) -> UserDevice:
    stmt = select(UserDevice).where(UserDevice.user_id == user_id, UserDevice.id == device_id)
    device = (await session.execute(stmt)).scalar_one_or_none()
    if device is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail={"code": "DEVICE_NOT_FOUND", "message": "Device not found."},
        )
    device.is_revoked = True
    device.fcm_token = None
    session.add(
        AuditLog(
            user_id=user_id,
            actor_type="USER",
            action="DEVICE_REVOKED",
            resource_type="user_devices",
            resource_id=str(device.id),
            metadata_json={"client_device_id": str(device.client_device_id)},
        )
    )
    await session.flush()
    return device


async def delete_user_account(session: AsyncSession, user: User) -> AccountDeletionResponse:
    user.status = "DELETING"
    await session.flush()

    msg_count = (
        await session.execute(select(func.count()).select_from(Message).where(Message.user_id == user.id))
    ).scalar_one()
    src_count = (
        await session.execute(select(func.count()).select_from(Source).where(Source.user_id == user.id))
    ).scalar_one()
    ki_count = (
        await session.execute(select(func.count()).select_from(KnowledgeItem).where(KnowledgeItem.user_id == user.id))
    ).scalar_one()

    try:
        import firebase_admin

        if firebase_admin._apps:
            firebase_auth.revoke_refresh_tokens(user.firebase_uid)
    except Exception as exc:
        logger.warning("Firebase refresh token revocation skipped/failed: %s", exc.__class__.__name__)

    uid_hash = sha256(str(user.id).encode("utf-8")).hexdigest()[:16]
    session.add(
        AuditLog(
            user_id=None,
            actor_type="USER",
            action="ACCOUNT_DELETED",
            resource_type="users",
            resource_id=uid_hash,
            metadata_json={
                "deleted_messages": msg_count,
                "deleted_sources": src_count,
                "deleted_knowledge_items": ki_count,
            },
        )
    )

    await session.execute(delete(User).where(User.id == user.id))
    await session.flush()

    return AccountDeletionResponse(
        status="DELETED",
        deleted_messages=msg_count,
        deleted_sources=src_count,
        deleted_knowledge_items=ki_count,
    )
