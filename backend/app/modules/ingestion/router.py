from fastapi import APIRouter, BackgroundTasks, Depends, HTTPException, Query, status

from app.core.config import get_settings
from app.core.rate_limit import RateLimiter, get_rate_limiter
from app.core.security import TenantContext, get_device_tenant_context, get_tenant_context
from app.db.models import utcnow
from app.modules.ingestion import service
from app.modules.ingestion.schemas import (
    BatchUploadRequest,
    BatchUploadResponse,
    CollectionEventBatchRequest,
    CollectionEventBatchResponse,
    MessageDeletionRequest,
    MessageDeletionResponse,
    MessageItemResponse,
    MessageListResponse,
)
from app.modules.outbox.dispatcher import dispatch_fast_path

router = APIRouter(prefix="/api/v1", tags=["ingestion"])


@router.post("/messages/batch", response_model=BatchUploadResponse)
async def upload_message_batch(
    payload: BatchUploadRequest,
    background_tasks: BackgroundTasks,
    tenant: TenantContext = Depends(get_device_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> BatchUploadResponse:
    assert tenant.device is not None
    settings = get_settings()
    await limiter.check_limit(f"sync:{tenant.user.id}", settings.rate_limit_sync_per_min)

    results, outbox_refs = await service.ingest_message_batch(
        session=tenant.session,
        user_id=tenant.user.id,
        device=tenant.device,
        raw_items=payload.items,
    )
    if outbox_refs:
        background_tasks.add_task(dispatch_fast_path, tenant.user.id, outbox_refs)

    return BatchUploadResponse(
        batch_id=payload.batch_id,
        server_time=utcnow(),
        results=results,
    )


@router.post("/messages/deletions", response_model=MessageDeletionResponse)
async def delete_messages(
    payload: MessageDeletionRequest,
    background_tasks: BackgroundTasks,
    tenant: TenantContext = Depends(get_device_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> MessageDeletionResponse:
    settings = get_settings()
    await limiter.check_limit(f"sync:{tenant.user.id}", settings.rate_limit_sync_per_min)

    resp, outbox_refs = await service.process_message_deletions(
        session=tenant.session,
        user_id=tenant.user.id,
        payload=payload,
    )
    if outbox_refs:
        background_tasks.add_task(dispatch_fast_path, tenant.user.id, outbox_refs)
    return resp


@router.post("/collection-events", response_model=CollectionEventBatchResponse)
async def upload_collection_events(
    payload: CollectionEventBatchRequest,
    tenant: TenantContext = Depends(get_device_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> CollectionEventBatchResponse:
    assert tenant.device is not None
    settings = get_settings()
    await limiter.check_limit(f"sync:{tenant.user.id}", settings.rate_limit_sync_per_min)

    recorded = await service.record_collection_events(
        session=tenant.session,
        user_id=tenant.user.id,
        device=tenant.device,
        events=payload.events,
    )
    return CollectionEventBatchResponse(recorded=recorded)


@router.get("/messages", response_model=MessageListResponse)
async def list_messages(
    limit: int = Query(default=20, ge=1, le=100),
    cursor: str | None = Query(default=None),
    tenant: TenantContext = Depends(get_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> MessageListResponse:
    settings = get_settings()
    await limiter.check_limit(f"read:{tenant.user.id}", settings.rate_limit_read_per_min)
    if cursor and service._decode_cursor(cursor) is None:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail={"code": "INVALID_CURSOR", "message": "Invalid pagination cursor."},
        )
    rows, next_cursor = await service.list_user_messages(
        session=tenant.session,
        user_id=tenant.user.id,
        limit=limit,
        cursor=cursor,
    )
    return MessageListResponse(
        items=[
            MessageItemResponse(
                remote_id=m.id,
                client_message_id=m.client_message_id,
                source_id=m.source_id,
                sender_name=m.sender_name,
                message_text=m.message_text,
                normalized_text=m.normalized_text,
                source_type=m.source_type,
                is_low_importance_channel=m.is_low_importance_channel,
                message_timestamp=m.message_timestamp,
                captured_at=m.captured_at,
                processing_status=m.processing_status,
            )
            for m in rows
        ],
        next_cursor=next_cursor,
    )
