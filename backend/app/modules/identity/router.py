from uuid import UUID

from fastapi import APIRouter, Depends

from app.core.security import TenantContext, get_tenant_context
from app.modules.identity import service
from app.modules.identity.schemas import (
    AccountDeletionResponse,
    DeviceResponse,
    RegisterDeviceRequest,
    UserProfileResponse,
)

router = APIRouter(prefix="/api/v1", tags=["identity"])


@router.get("/auth/me", response_model=UserProfileResponse)
async def get_me(tenant: TenantContext = Depends(get_tenant_context)) -> UserProfileResponse:
    u = tenant.user
    return UserProfileResponse(
        id=u.id,
        email=u.email,
        display_name=u.display_name,
        status=u.status,
        daily_llm_token_budget=u.daily_llm_token_budget,
        created_at=u.created_at,
    )


@router.put("/devices/me", response_model=DeviceResponse)
async def register_device(
    payload: RegisterDeviceRequest,
    tenant: TenantContext = Depends(get_tenant_context),
) -> DeviceResponse:
    device = await service.register_or_update_device(tenant.session, tenant.user, payload)
    return DeviceResponse(
        id=device.id,
        client_device_id=device.client_device_id,
        device_name=device.device_name,
        os_version=device.os_version,
        app_version=device.app_version,
        is_revoked=device.is_revoked,
        last_seen_at=device.last_seen_at,
    )


@router.get("/devices", response_model=list[DeviceResponse])
async def get_devices(tenant: TenantContext = Depends(get_tenant_context)) -> list[DeviceResponse]:
    devices = await service.list_user_devices(tenant.session, tenant.user.id)
    return [
        DeviceResponse(
            id=d.id,
            client_device_id=d.client_device_id,
            device_name=d.device_name,
            os_version=d.os_version,
            app_version=d.app_version,
            is_revoked=d.is_revoked,
            last_seen_at=d.last_seen_at,
        )
        for d in devices
    ]


@router.post("/devices/{device_id}/revoke", response_model=DeviceResponse)
async def revoke_device(
    device_id: UUID,
    tenant: TenantContext = Depends(get_tenant_context),
) -> DeviceResponse:
    device = await service.revoke_user_device(tenant.session, tenant.user.id, device_id)
    return DeviceResponse(
        id=device.id,
        client_device_id=device.client_device_id,
        device_name=device.device_name,
        os_version=device.os_version,
        app_version=device.app_version,
        is_revoked=device.is_revoked,
        last_seen_at=device.last_seen_at,
    )


@router.delete("/account", response_model=AccountDeletionResponse)
async def delete_account(
    tenant: TenantContext = Depends(get_tenant_context),
) -> AccountDeletionResponse:
    return await service.delete_user_account(tenant.session, tenant.user)
