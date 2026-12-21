from uuid import UUID

from fastapi import APIRouter, BackgroundTasks, Depends

from app.core.config import get_settings
from app.core.rate_limit import RateLimiter, get_rate_limiter
from app.core.security import TenantContext, get_device_tenant_context, get_tenant_context
from app.modules.outbox.dispatcher import dispatch_fast_path
from app.modules.sources import service
from app.modules.sources.schemas import (
    SourceDeleteResponse,
    SourceResponse,
    SourceSyncRequest,
    SourceSyncResponse,
)

router = APIRouter(prefix="/api/v1", tags=["sources"])


@router.get("/sources", response_model=list[SourceResponse])
async def get_sources(
    tenant: TenantContext = Depends(get_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> list[SourceResponse]:
    settings = get_settings()
    await limiter.check_limit(f"read:{tenant.user.id}", settings.rate_limit_read_per_min)
    return await service.list_active_sources(tenant.session, tenant.user.id)


@router.post("/sources/sync", response_model=SourceSyncResponse)
async def sync_sources(
    payload: SourceSyncRequest,
    background_tasks: BackgroundTasks,
    tenant: TenantContext = Depends(get_device_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> SourceSyncResponse:
    settings = get_settings()
    await limiter.check_limit(f"sync:{tenant.user.id}", settings.rate_limit_sync_per_min)
    synced, outbox_refs = await service.sync_sources(tenant.session, tenant.user.id, payload.sources)
    if outbox_refs:
        background_tasks.add_task(dispatch_fast_path, tenant.user.id, outbox_refs)
    return SourceSyncResponse(sources=synced)


@router.delete("/sources/{client_source_id}", response_model=SourceDeleteResponse)
async def delete_source(
    client_source_id: UUID,
    background_tasks: BackgroundTasks,
    tenant: TenantContext = Depends(get_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> SourceDeleteResponse:
    settings = get_settings()
    await limiter.check_limit(f"sync:{tenant.user.id}", settings.rate_limit_sync_per_min)
    resp, outbox_refs = await service.delete_source(tenant.session, tenant.user.id, client_source_id)
    if outbox_refs:
        background_tasks.add_task(dispatch_fast_path, tenant.user.id, outbox_refs)
    return resp
