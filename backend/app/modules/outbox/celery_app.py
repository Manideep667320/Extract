import asyncio
import logging
from datetime import UTC, datetime
from uuid import UUID

from celery import Celery
from sqlalchemy import delete, func, select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.config import get_settings
from app.core.database import build_async_engine, set_tenant_context
from app.db.models import KnowledgeItem, KnowledgeSource, Message, OutboxEvent
from app.intelligence.pipeline import IntelligencePipeline
from app.modules.knowledge.service import expire_overdue_knowledge_items

logger = logging.getLogger(__name__)
settings = get_settings()

celery_app = Celery(
    "extract_worker",
    broker=settings.redis_url,
    backend=settings.redis_url,
)

celery_app.conf.update(
    task_serializer="json",
    result_serializer="json",
    accept_content=["json"],
    timezone="UTC",
    enable_utc=True,
    task_acks_late=True,
    task_reject_on_worker_lost=True,
    worker_prefetch_multiplier=1,
    task_routes={
        "app.modules.outbox.celery_app.process_ingested_message": {"queue": "ingest_rules"},
        "app.modules.outbox.celery_app.recompute_provenance_after_delete": {"queue": "knowledge_maintenance"},
    },
)


async def handle_process_ingested_message(
    session: AsyncSession,
    outbox_event_id: UUID,
    user_id: UUID,
    pipeline: IntelligencePipeline | None = None,
) -> str:
    """
    Idempotent worker handler for MESSAGE_INGESTED outbox events.
    Executes the 6-stage deterministic + selective-LLM intelligence pipeline under tenant RLS.
    """
    await set_tenant_context(session, user_id)

    event = (
        await session.execute(
            select(OutboxEvent).where(
                OutboxEvent.id == outbox_event_id,
                OutboxEvent.user_id == user_id,
            )
        )
    ).scalar_one_or_none()
    if event is None:
        return "MISSING_EVENT"
    if event.status == "COMPLETED":
        return "ALREADY_COMPLETED"

    message_id = UUID(str(event.payload["message_id"]))
    msg = (
        await session.execute(
            select(Message).where(
                Message.id == message_id,
                Message.user_id == user_id,
            )
        )
    ).scalar_one_or_none()

    if msg is not None and msg.deleted_at is None and msg.processing_status in ("PENDING", "CANDIDATE_QUEUED"):
        engine = pipeline or IntelligencePipeline(settings=get_settings())
        await engine.process_message(session=session, user_id=user_id, message=msg)

    event.status = "COMPLETED"
    event.locked_until = None
    event.updated_at = datetime.now(UTC)
    return "COMPLETED"


async def handle_recompute_provenance_after_delete(
    session: AsyncSession,
    outbox_event_id: UUID,
    user_id: UUID,
) -> str:
    """
    Idempotent cleanup removing orphaned knowledge_items after source/message deletions.
    """
    await set_tenant_context(session, user_id)

    event = (
        await session.execute(
            select(OutboxEvent).where(
                OutboxEvent.id == outbox_event_id,
                OutboxEvent.user_id == user_id,
            )
        )
    ).scalar_one_or_none()
    if event is None:
        return "MISSING_EVENT"
    if event.status == "COMPLETED":
        return "ALREADY_COMPLETED"

    raw_ids = event.payload.get("knowledge_item_ids", [])
    item_ids = [UUID(str(k)) for k in raw_ids]
    for item_id in item_ids:
        remaining = (
            await session.execute(
                select(func.count())
                .select_from(KnowledgeSource)
                .where(
                    KnowledgeSource.knowledge_item_id == item_id,
                    KnowledgeSource.user_id == user_id,
                )
            )
        ).scalar_one()
        if remaining == 0:
            await session.execute(
                delete(KnowledgeItem).where(
                    KnowledgeItem.id == item_id,
                    KnowledgeItem.user_id == user_id,
                )
            )

    event.status = "COMPLETED"
    event.locked_until = None
    event.updated_at = datetime.now(UTC)
    return "COMPLETED"


def _run_in_worker_loop(coro_factory):
    async def _runner():
        engine = build_async_engine()
        factory = async_sessionmaker(
            bind=engine,
            class_=AsyncSession,
            expire_on_commit=False,
        )
        try:
            return await coro_factory(factory)
        finally:
            await engine.dispose()

    return asyncio.run(_runner())


@celery_app.task(
    name="app.modules.outbox.celery_app.process_ingested_message",
    bind=True,
    autoretry_for=(Exception,),
    retry_backoff=True,
    retry_jitter=True,
    max_retries=5,
    soft_time_limit=45,
    time_limit=60,
)
def process_ingested_message(self, outbox_event_id: str, user_id: str) -> str:
    async def _run(factory: async_sessionmaker[AsyncSession]) -> str:
        async with factory() as session, session.begin():
            return await handle_process_ingested_message(
                session, UUID(outbox_event_id), UUID(user_id)
            )

    return _run_in_worker_loop(_run)


@celery_app.task(
    name="app.modules.outbox.celery_app.recompute_provenance_after_delete",
    bind=True,
    autoretry_for=(Exception,),
    retry_backoff=True,
    retry_jitter=True,
    max_retries=5,
    soft_time_limit=45,
    time_limit=60,
)
def recompute_provenance_after_delete(self, outbox_event_id: str, user_id: str) -> str:
    async def _run(factory: async_sessionmaker[AsyncSession]) -> str:
        async with factory() as session, session.begin():
            return await handle_recompute_provenance_after_delete(
                session, UUID(outbox_event_id), UUID(user_id)
            )

    return _run_in_worker_loop(_run)


@celery_app.task(
    name="app.modules.outbox.celery_app.expire_overdue_knowledge_items",
    bind=True,
    autoretry_for=(Exception,),
    retry_backoff=True,
    max_retries=3,
)
def expire_overdue_knowledge_items_task(self) -> int:
    async def _run(factory: async_sessionmaker[AsyncSession]) -> int:
        async with factory() as session, session.begin():
            return await expire_overdue_knowledge_items(session)

    return _run_in_worker_loop(_run)
