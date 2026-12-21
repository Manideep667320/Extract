from datetime import UTC, datetime, timedelta
from hashlib import sha256
from uuid import uuid4

from sqlalchemy import select

from app.db.models import KnowledgeItem, KnowledgeSource, Message, OutboxEvent, Source, User
from app.modules.outbox.celery_app import (
    handle_process_ingested_message,
    handle_recompute_provenance_after_delete,
)
from app.modules.outbox.dispatcher import (
    dispatch_fast_path,
    drain_user_outbox_inline,
    sweep_outbox_once,
)


class FailingPublisher:
    def publish(self, event_id, user_id, event_type: str) -> None:
        raise ConnectionError("Redis unavailable")


class RecordingPublisher:
    def __init__(self) -> None:
        self.published: list[tuple] = []

    def publish(self, event_id, user_id, event_type: str) -> None:
        self.published.append((event_id, user_id, event_type))


def _fp(s: str) -> str:
    return sha256(s.encode("utf-8")).hexdigest()


async def test_outbox_redis_down_recovery_dlq_and_idempotent_tasks(db_session_factory):
    now = datetime.now(UTC)
    async with db_session_factory() as s, s.begin():
        user = User(firebase_uid="uid-outbox", status="ACTIVE")
        s.add(user)
        await s.flush()
        src = Source(
            user_id=user.id,
            client_source_id=uuid4(),
            platform="WHATSAPP",
            display_name="Jobs",
            normalized_name="jobs",
        )
        s.add(src)
        await s.flush()
        msg = Message(
            user_id=user.id,
            source_id=src.id,
            client_message_id=uuid4(),
            sender_name="Alice",
            message_text="Hiring backend engineer",
            normalized_text="Hiring backend engineer",
            source_type="NOTIFICATION",
            message_timestamp=now,
            captured_at=now,
            client_fingerprint=_fp("m1"),
            minute_bucket_hash=_fp("mb1"),
        )
        s.add(msg)
        await s.flush()
        ev = OutboxEvent(
            user_id=user.id,
            aggregate_type="message",
            aggregate_id=msg.id,
            event_type="MESSAGE_INGESTED",
            idempotency_key=f"msg_ingest:{msg.id}",
            payload={"message_id": str(msg.id)},
            status="PENDING",
            max_attempts=2,
        )
        s.add(ev)
        await s.flush()
        user_id, src_id, msg_id, ev_id = user.id, src.id, msg.id, ev.id

    # 1. Fast-path fails when Redis is down -> row stays PENDING
    dispatched = await dispatch_fast_path(
        user_id=user_id,
        event_refs=[(ev_id, "MESSAGE_INGESTED")],
        session_factory=db_session_factory,
        publisher=FailingPublisher(),
    )
    assert dispatched == 0

    # 2. Sweeper fails on attempt 1 -> resets to PENDING with backoff
    assert await sweep_outbox_once(db_session_factory, FailingPublisher()) == 0
    async with db_session_factory() as s:
        row = (await s.execute(select(OutboxEvent).where(OutboxEvent.id == ev_id))).scalar_one()
        assert row.status == "PENDING"
        assert row.attempts == 1
        row.available_at = now - timedelta(seconds=1)
        await s.commit()

    # 3. Sweeper fails on attempt 2 (max_attempts=2) -> moves to DEAD_LETTER
    assert await sweep_outbox_once(db_session_factory, FailingPublisher()) == 0
    async with db_session_factory() as s:
        row = (await s.execute(select(OutboxEvent).where(OutboxEvent.id == ev_id))).scalar_one()
        assert row.status == "DEAD_LETTER"

    # Reset for successful sweep & idempotent Celery task execution
    async with db_session_factory() as s, s.begin():
        row = (await s.execute(select(OutboxEvent).where(OutboxEvent.id == ev_id))).scalar_one()
        row.status = "PENDING"
        row.attempts = 0
        row.available_at = now - timedelta(seconds=1)

    rec = RecordingPublisher()
    assert await sweep_outbox_once(db_session_factory, rec) == 1
    assert len(rec.published) == 1

    # 4. Run MESSAGE_INGESTED worker handler twice -> idempotent + Step 6 extraction runs
    async with db_session_factory() as s, s.begin():
        assert await handle_process_ingested_message(s, ev_id, user_id) == "COMPLETED"
    async with db_session_factory() as s:
        async with s.begin():
            assert await handle_process_ingested_message(s, ev_id, user_id) == "ALREADY_COMPLETED"
        m = (await s.execute(select(Message).where(Message.id == msg_id))).scalar_one()
        assert m.processing_status == "PROCESSED"
        assert any("JOB_INTERNSHIP" in r for r in m.candidate_reasons)
        linked = (
            await s.execute(select(KnowledgeSource).where(KnowledgeSource.message_id == msg_id))
        ).scalar_one_or_none()
        assert linked is not None

    # 5. Test provenance cleanup handler deletes orphaned items and preserves supported items
    async with db_session_factory() as s, s.begin():
        orphan_ki = KnowledgeItem(
            user_id=user_id,
            category="JOB_INTERNSHIP",
            title="Orphan Opp",
            summary="No remaining sources",
            canonical_hash=_fp("orphan"),
        )
        supported_ki = KnowledgeItem(
            user_id=user_id,
            category="JOB_INTERNSHIP",
            title="Supported Opp",
            summary="Still linked to msg",
            canonical_hash=_fp("supported"),
        )
        s.add_all([orphan_ki, supported_ki])
        await s.flush()
        s.add(
            KnowledgeSource(
                knowledge_item_id=supported_ki.id,
                message_id=msg_id,
                user_id=user_id,
                source_id=src_id,
                contribution_type="PRIMARY",
            )
        )
        prov_ev = OutboxEvent(
            user_id=user_id,
            aggregate_type="source_deletion",
            aggregate_id=src_id,
            event_type="RECOMPUTE_PROVENANCE_AFTER_DELETE",
            idempotency_key=f"prov:{uuid4()}",
            payload={"knowledge_item_ids": [str(orphan_ki.id), str(supported_ki.id)]},
            status="PENDING",
        )
        s.add(prov_ev)
        await s.flush()
        orphan_id, supported_id, prov_ev_id = orphan_ki.id, supported_ki.id, prov_ev.id

    async with db_session_factory() as s, s.begin():
        assert await handle_recompute_provenance_after_delete(s, prov_ev_id, user_id) == "COMPLETED"

    async with db_session_factory() as s:
        assert (await s.execute(select(KnowledgeItem).where(KnowledgeItem.id == orphan_id))).scalar_one_or_none() is None
        assert (await s.execute(select(KnowledgeItem).where(KnowledgeItem.id == supported_id))).scalar_one_or_none() is not None


async def test_inline_outbox_dispatch_and_backlog_drain(db_session_factory):
    now = datetime.now(UTC)
    async with db_session_factory() as s, s.begin():
        user = User(firebase_uid="uid-inline", status="ACTIVE")
        s.add(user)
        await s.flush()
        src = Source(
            user_id=user.id,
            client_source_id=uuid4(),
            platform="WHATSAPP",
            display_name="Internships",
            normalized_name="internships",
        )
        s.add(src)
        await s.flush()
        m1 = Message(
            user_id=user.id,
            source_id=src.id,
            client_message_id=uuid4(),
            sender_name="Coord",
            message_text="Software Engineering Intern at AcmeLabs stipend 30,000/month apply https://acmelabs.dev/intern",
            normalized_text="Software Engineering Intern at AcmeLabs stipend 30,000/month apply https://acmelabs.dev/intern",
            source_type="NOTIFICATION",
            message_timestamp=now,
            captured_at=now,
            client_fingerprint=_fp("inline-1"),
            minute_bucket_hash=_fp("inline-mb-1"),
        )
        m2 = Message(
            user_id=user.id,
            source_id=src.id,
            client_message_id=uuid4(),
            sender_name="Coord",
            message_text="Hackathon 2026 registration open at https://hack.dev/apply prize pool 1,00,000",
            normalized_text="Hackathon 2026 registration open at https://hack.dev/apply prize pool 1,00,000",
            source_type="NOTIFICATION",
            message_timestamp=now,
            captured_at=now,
            client_fingerprint=_fp("inline-2"),
            minute_bucket_hash=_fp("inline-mb-2"),
        )
        s.add_all([m1, m2])
        await s.flush()
        ev1 = OutboxEvent(
            user_id=user.id,
            aggregate_type="message",
            aggregate_id=m1.id,
            event_type="MESSAGE_INGESTED",
            idempotency_key=f"msg_ingest:{m1.id}",
            payload={"message_id": str(m1.id)},
            status="PENDING",
        )
        ev2 = OutboxEvent(
            user_id=user.id,
            aggregate_type="message",
            aggregate_id=m2.id,
            event_type="MESSAGE_INGESTED",
            idempotency_key=f"msg_ingest:{m2.id}",
            payload={"message_id": str(m2.id)},
            status="DISPATCHED",
        )
        s.add_all([ev1, ev2])
        await s.flush()
        user_id, ev1_id, ev2_id = user.id, ev1.id, ev2.id

    # Inline fast-path processes ev1 directly without Redis/Celery
    completed = await dispatch_fast_path(
        user_id=user_id,
        event_refs=[(ev1_id, "MESSAGE_INGESTED")],
        session_factory=db_session_factory,
        inline=True,
    )
    assert completed == 1

    # Drain picks up ev2 (even if previously left DISPATCHED by a missing worker)
    drained = await drain_user_outbox_inline(user_id=user_id, session_factory=db_session_factory)
    assert drained == 1

    async with db_session_factory() as s:
        e1 = (await s.execute(select(OutboxEvent).where(OutboxEvent.id == ev1_id))).scalar_one()
        e2 = (await s.execute(select(OutboxEvent).where(OutboxEvent.id == ev2_id))).scalar_one()
        assert e1.status == "COMPLETED"
        assert e2.status == "COMPLETED"
        items = (await s.execute(select(KnowledgeItem).where(KnowledgeItem.user_id == user_id))).scalars().all()
        assert len(items) == 2
