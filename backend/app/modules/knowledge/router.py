from uuid import UUID

from fastapi import APIRouter, BackgroundTasks, Depends, HTTPException, Query, status
from sqlalchemy import select

from app.core.config import get_settings
from app.core.rate_limit import RateLimiter, get_rate_limiter
from app.core.security import TenantContext, get_tenant_context
from app.db.models import OutboxEvent
from app.modules.knowledge import service
from app.modules.knowledge.schemas import (
    FeedbackEntryResponse,
    FeedbackRequest,
    KnowledgeDetailResponse,
    KnowledgeFeedResponse,
    KnowledgeSearchResponse,
    SavedItemResponse,
    SavedListResponse,
    SaveItemRequest,
)
from app.modules.outbox.dispatcher import drain_user_outbox_inline

router = APIRouter(prefix="/api/v1", tags=["knowledge"])


@router.get("/knowledge/feed", response_model=KnowledgeFeedResponse)
async def get_knowledge_feed(
    background_tasks: BackgroundTasks,
    limit: int = Query(default=20, ge=1, le=100),
    cursor: str | None = Query(default=None),
    category: str | None = Query(default=None),
    status_filter: str | None = Query(default="ACTIVE", alias="status"),
    source_id: UUID | None = Query(default=None),
    deadline_within_days: int | None = Query(default=None, ge=1, le=365),
    tenant: TenantContext = Depends(get_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> KnowledgeFeedResponse:
    settings = get_settings()
    await limiter.check_limit(f"read:{tenant.user.id}", settings.rate_limit_read_per_min)
    if cursor and service.decode_cursor(cursor) is None:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail={"code": "INVALID_CURSOR", "message": "Invalid pagination cursor."},
        )

    if settings.outbox_inline_processing:
        has_backlog = (
            await tenant.session.execute(
                select(OutboxEvent.id)
                .where(
                    OutboxEvent.user_id == tenant.user.id,
                    OutboxEvent.status.in_(("PENDING", "DISPATCHED")),
                )
                .limit(1)
            )
        ).scalar_one_or_none()
        if has_backlog is not None:
            background_tasks.add_task(drain_user_outbox_inline, tenant.user.id)

    items, next_cursor = await service.list_knowledge_feed(
        tenant.session,
        tenant.user.id,
        limit=limit,
        cursor=cursor,
        category=category,
        status_filter=status_filter,
        source_id=source_id,
        deadline_within_days=deadline_within_days,
    )
    return KnowledgeFeedResponse(items=items, next_cursor=next_cursor)


@router.get("/search", response_model=KnowledgeSearchResponse)
async def search_knowledge_items(
    q: str | None = Query(default=None, max_length=200),
    category: str | None = Query(default=None),
    status_filter: str | None = Query(default=None, alias="status"),
    source_id: UUID | None = Query(default=None),
    deadline_within_days: int | None = Query(default=None, ge=1, le=365),
    include_messages: bool = Query(default=False),
    limit: int = Query(default=20, ge=1, le=100),
    cursor: str | None = Query(default=None),
    tenant: TenantContext = Depends(get_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> KnowledgeSearchResponse:
    settings = get_settings()
    await limiter.check_limit(f"read:{tenant.user.id}", settings.rate_limit_read_per_min)
    if cursor and service.decode_cursor(cursor) is None:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail={"code": "INVALID_CURSOR", "message": "Invalid pagination cursor."},
        )

    items, matching_messages, next_cursor = await service.search_knowledge(
        tenant.session,
        tenant.user.id,
        q=q,
        category=category,
        status_filter=status_filter,
        source_id=source_id,
        deadline_within_days=deadline_within_days,
        include_messages=include_messages,
        limit=limit,
        cursor=cursor,
    )
    return KnowledgeSearchResponse(
        items=items,
        matching_messages=matching_messages,
        next_cursor=next_cursor,
    )


@router.get("/knowledge/{knowledge_item_id}", response_model=KnowledgeDetailResponse)
async def get_knowledge_item_detail(
    knowledge_item_id: UUID,
    tenant: TenantContext = Depends(get_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> KnowledgeDetailResponse:
    settings = get_settings()
    await limiter.check_limit(f"read:{tenant.user.id}", settings.rate_limit_read_per_min)
    return await service.get_knowledge_detail(tenant.session, tenant.user.id, knowledge_item_id)


@router.get("/saved", response_model=SavedListResponse)
async def list_saved(
    limit: int = Query(default=20, ge=1, le=100),
    cursor: str | None = Query(default=None),
    tenant: TenantContext = Depends(get_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> SavedListResponse:
    settings = get_settings()
    await limiter.check_limit(f"read:{tenant.user.id}", settings.rate_limit_read_per_min)
    if cursor and service.decode_cursor(cursor) is None:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail={"code": "INVALID_CURSOR", "message": "Invalid pagination cursor."},
        )
    items, next_cursor = await service.list_saved_items(
        tenant.session, tenant.user.id, limit=limit, cursor=cursor
    )
    return SavedListResponse(items=items, next_cursor=next_cursor)


@router.put("/saved/{knowledge_item_id}", response_model=SavedItemResponse)
async def save_knowledge_item(
    knowledge_item_id: UUID,
    payload: SaveItemRequest,
    tenant: TenantContext = Depends(get_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> SavedItemResponse:
    settings = get_settings()
    await limiter.check_limit(f"sync:{tenant.user.id}", settings.rate_limit_sync_per_min)
    return await service.upsert_saved_item(tenant.session, tenant.user.id, knowledge_item_id, payload)


@router.delete("/saved/{knowledge_item_id}")
async def unsave_knowledge_item(
    knowledge_item_id: UUID,
    tenant: TenantContext = Depends(get_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> dict:
    settings = get_settings()
    await limiter.check_limit(f"sync:{tenant.user.id}", settings.rate_limit_sync_per_min)
    return await service.remove_saved_item(tenant.session, tenant.user.id, knowledge_item_id)


@router.post("/knowledge/{knowledge_item_id}/feedback", response_model=FeedbackEntryResponse)
async def post_knowledge_feedback(
    knowledge_item_id: UUID,
    payload: FeedbackRequest,
    tenant: TenantContext = Depends(get_tenant_context),
    limiter: RateLimiter = Depends(get_rate_limiter),
) -> FeedbackEntryResponse:
    settings = get_settings()
    await limiter.check_limit(f"sync:{tenant.user.id}", settings.rate_limit_sync_per_min)
    return await service.submit_feedback(tenant.session, tenant.user.id, knowledge_item_id, payload)
