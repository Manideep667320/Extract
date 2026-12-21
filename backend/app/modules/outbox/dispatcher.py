import asyncio
import logging
from datetime import UTC, datetime, timedelta
from typing import Protocol
from uuid import UUID

from sqlalchemy import and_, or_, select, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.config import get_settings
from app.core.database import build_async_engine, get_session_factory, set_tenant_context
from app.db.models import OutboxEvent
from app.modules.outbox.celery_app import (
    process_ingested_message,
    recompute_provenance_after_delete,
)

logger = logging.getLogger(__name__)

EVENT_TASK_MAP = {
    "MESSAGE_INGESTED": process_ingested_message,
    "RECOMPUTE_PROVENANCE_AFTER_DELETE": recompute_provenance_after_delete,
}


class OutboxPublisher(Protocol):
    def publish(self, event_id: UUID, user_id: UUID, event_type: str) -> None:
        ...


class CeleryOutboxPublisher:
    def publish(self, event_id: UUID, user_id: UUID, event_type: str) -> None:
        task = EVENT_TASK_MAP.get(event_type)
        if task is None:
            raise ValueError(f"Unsupported outbox event_type: {event_type}")
        task.delay(str(event_id), str(user_id))


async def dispatch_fast_path(
    user_id: UUID,
    event_refs: list[tuple[UUID, str]],
    session_factory: async_sessionmaker[AsyncSession] | None = None,
    publisher: OutboxPublisher | None = None,
) -> int:
    """
    Best-effort immediate Redis dispatch after PostgreSQL commit.
    If Redis is unreachable, events remain PENDING in outbox_events for the sweeper.
    """
    if not event_refs:
        return 0
    pub = publisher or CeleryOutboxPublisher()
    factory = session_factory or get_session_factory()
    now = datetime.now(UTC)
    dispatched_ids: list[UUID] = []

    for event_id, event_type in event_refs:
        try:
            pub.publish(event_id, user_id, event_type)
            dispatched_ids.append(event_id)
        except Exception as exc:
            logger.warning(
                "Fast-path outbox publish failed; leaving event PENDING for sweeper: %s",
                exc.__class__.__name__,
                extra={"outbox_event_id": str(event_id), "user_id": str(user_id)},
            )

    if not dispatched_ids:
        return 0

    try:
        async with factory() as session, session.begin():
            await set_tenant_context(session, user_id)
            rows = (
                await session.execute(
                    select(OutboxEvent).where(
                        OutboxEvent.id.in_(dispatched_ids),
                        OutboxEvent.user_id == user_id,
                        OutboxEvent.status == "PENDING",
                    )
                )
            ).scalars().all()
            for row in rows:
                row.status = "DISPATCHED"
                row.locked_until = now + timedelta(seconds=60)
                row.attempts += 1
                row.updated_at = now
    except Exception as exc:
        logger.warning("Failed marking fast-path outbox rows DISPATCHED: %s", exc.__class__.__name__)
    return len(dispatched_ids)


async def claim_pending_events(session: AsyncSession, batch_size: int = 100) -> list[OutboxEvent]:
    """
    Claims PENDING or expired-lease DISPATCHED outbox events.
    Uses SECURITY DEFINER claim_outbox_events(INT) on PostgreSQL and portable SQLAlchemy on SQLite.
    """
    bind = session.get_bind()
    if bind is not None and bind.dialect.name == "postgresql":
        rows = (
            await session.execute(
                text("SELECT * FROM claim_outbox_events(:batch_size)").bindparams(batch_size=batch_size)
            )
        ).mappings().all()
        ids = [r["id"] for r in rows]
        if not ids:
            return []
        return list((await session.execute(select(OutboxEvent).where(OutboxEvent.id.in_(ids)))).scalars().all())

    now = datetime.now(UTC)
    stmt = (
        select(OutboxEvent)
        .where(
            or_(
                and_(OutboxEvent.status == "PENDING", OutboxEvent.available_at <= now),
                and_(OutboxEvent.status == "DISPATCHED", OutboxEvent.locked_until < now),
            )
        )
        .order_by(OutboxEvent.created_at.asc())
        .limit(batch_size)
    )
    events = list((await session.execute(stmt)).scalars().all())
    for ev in events:
        ev.status = "DISPATCHED"
        ev.locked_until = now + timedelta(seconds=60)
        ev.attempts += 1
        ev.updated_at = now
    return events


async def sweep_outbox_once(
    session_factory: async_sessionmaker[AsyncSession],
    publisher: OutboxPublisher,
    batch_size: int = 100,
) -> int:
    """Claims up to batch_size due outbox events and publishes them with backoff/DLQ recovery."""
    async with session_factory() as session, session.begin():
        claimed = await claim_pending_events(session, batch_size=batch_size)
        if not claimed:
            return 0
        now = datetime.now(UTC)
        dispatched = 0
        for ev in claimed:
            try:
                publisher.publish(ev.id, ev.user_id, ev.event_type)
                dispatched += 1
            except Exception as exc:
                ev.last_error = exc.__class__.__name__
                ev.locked_until = None
                ev.updated_at = now
                if ev.attempts >= ev.max_attempts:
                    ev.status = "DEAD_LETTER"
                else:
                    backoff_seconds = min(600, 5 * (2 ** ev.attempts))
                    ev.status = "PENDING"
                    ev.available_at = now + timedelta(seconds=backoff_seconds)
        return dispatched


async def run_adaptive_sweeper() -> None:
    """
    Neon compute-friendly outbox sweeper loop.
    Polls frequently while backlog is active, then backs off up to OUTBOX_MAX_POLL_SECONDS when idle.
    """
    settings = get_settings()
    engine = build_async_engine(settings.dispatcher_database_url or settings.database_url)
    factory = async_sessionmaker(bind=engine, class_=AsyncSession, expire_on_commit=False)
    publisher = CeleryOutboxPublisher()

    poll_interval = settings.outbox_min_poll_seconds
    logger.info("Starting adaptive outbox sweeper (min=%.1fs max=%.1fs)", settings.outbox_min_poll_seconds, settings.outbox_max_poll_seconds)
    try:
        while True:
            try:
                count = await sweep_outbox_once(factory, publisher, batch_size=settings.outbox_batch_size)
                if count > 0:
                    poll_interval = settings.outbox_min_poll_seconds
                else:
                    poll_interval = min(settings.outbox_max_poll_seconds, poll_interval * 2.0)
            except Exception as exc:
                logger.error("Outbox sweep iteration error: %s", exc.__class__.__name__)
                poll_interval = min(settings.outbox_max_poll_seconds, poll_interval * 2.0)
            await asyncio.sleep(poll_interval)
    finally:
        await engine.dispose()


if __name__ == "__main__":
    asyncio.run(run_adaptive_sweeper())
