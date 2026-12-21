from hashlib import sha256
from uuid import UUID, uuid4

from sqlalchemy import select

from app.db.models import AuditLog, KnowledgeItem, KnowledgeSource, Message, OutboxEvent, User


def _fp(s: str) -> str:
    return sha256(s.encode("utf-8")).hexdigest()


async def test_message_deletions_and_account_cascade(client, db_session_factory):
    dev_id = str(uuid4())
    headers = {"Authorization": "Bearer token-user-a", "X-Device-Id": dev_id}
    await client.put(
        "/api/v1/devices/me",
        headers={"Authorization": "Bearer token-user-a"},
        json={"client_device_id": dev_id, "device_name": "Pixel"},
    )
    src_id = str(uuid4())
    await client.post(
        "/api/v1/sources/sync",
        headers=headers,
        json={"sources": [{"client_source_id": src_id, "display_name": "Hackathons"}]},
    )

    msg1_id = str(uuid4())
    msg2_id = str(uuid4())
    up = await client.post(
        "/api/v1/messages/batch",
        headers=headers,
        json={
            "batch_id": str(uuid4()),
            "items": [
                {
                    "client_message_id": msg1_id,
                    "client_source_id": src_id,
                    "sender_name": "Alice",
                    "message_text": "Hackathon 1",
                    "source_type": "NOTIFICATION",
                    "message_timestamp": "2026-12-07T09:00:00Z",
                    "captured_at": "2026-12-07T09:00:00Z",
                    "client_fingerprint": _fp("hack1"),
                },
                {
                    "client_message_id": msg2_id,
                    "client_source_id": src_id,
                    "sender_name": "Bob",
                    "message_text": "Hackathon 2",
                    "source_type": "NOTIFICATION",
                    "message_timestamp": "2026-12-07T10:00:00Z",
                    "captured_at": "2026-12-07T10:00:00Z",
                    "client_fingerprint": _fp("hack2"),
                },
            ],
        },
    )
    remote_msg1_id = up.json()["results"][0]["remote_id"]

    # Seed a linked KnowledgeItem + KnowledgeSource to verify provenance recompute queueing
    async with db_session_factory() as s, s.begin():
        msg1 = (await s.execute(select(Message).where(Message.id == UUID(remote_msg1_id)))).scalar_one()
        ki = KnowledgeItem(
            user_id=msg1.user_id,
            category="HACKATHON_EVENT",
            title="National AI Hackathon",
            summary="Open for students",
            canonical_hash=_fp("ki1"),
        )
        s.add(ki)
        await s.flush()
        s.add(
            KnowledgeSource(
                knowledge_item_id=ki.id,
                message_id=msg1.id,
                user_id=msg1.user_id,
                source_id=msg1.source_id,
                contribution_type="PRIMARY",
            )
        )

    # Delete msg1 by tombstone
    missing_id = str(uuid4())
    del_resp = await client.post(
        "/api/v1/messages/deletions",
        headers=headers,
        json={"message_ids": [msg1_id, missing_id]},
    )
    assert del_resp.status_code == 200
    body = del_resp.json()
    assert body["deleted_count"] == 1
    assert body["provenance_recompute_queued"] is True
    assert [r["status"] for r in body["results"]] == ["DELETED", "NOT_FOUND"]

    async with db_session_factory() as s:
        recompute_events = (
            await s.execute(
                select(OutboxEvent).where(OutboxEvent.event_type == "RECOMPUTE_PROVENANCE_AFTER_DELETE")
            )
        ).scalars().all()
        assert len(recompute_events) == 1

    # Delete account -> cascades all messages/sources/user row, keeps anonymized audit log receipt
    acc_del = await client.delete("/api/v1/account", headers={"Authorization": "Bearer token-user-a"})
    assert acc_del.status_code == 200
    assert acc_del.json()["status"] == "DELETED"
    assert acc_del.json()["deleted_messages"] == 1
    assert acc_del.json()["deleted_sources"] == 1

    async with db_session_factory() as s:
        users = (await s.execute(select(User))).scalars().all()
        msgs = (await s.execute(select(Message))).scalars().all()
        audits = (await s.execute(select(AuditLog).where(AuditLog.action == "ACCOUNT_DELETED"))).scalars().all()
        assert users == []
        assert msgs == []
        assert len(audits) == 1
        assert audits[0].user_id is None
