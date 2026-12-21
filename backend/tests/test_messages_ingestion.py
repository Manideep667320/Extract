from hashlib import sha256
from uuid import uuid4

from sqlalchemy import select

from app.db.models import OutboxEvent


def _fp(text: str) -> str:
    return sha256(text.encode("utf-8")).hexdigest()


async def _setup_user_with_source(client, token: str, group_name: str = "AI Internships") -> tuple[str, str]:
    dev_id = str(uuid4())
    await client.put(
        "/api/v1/devices/me",
        headers={"Authorization": f"Bearer {token}"},
        json={"client_device_id": dev_id, "device_name": "Pixel"},
    )
    src_id = str(uuid4())
    resp = await client.post(
        "/api/v1/sources/sync",
        headers={"Authorization": f"Bearer {token}", "X-Device-Id": dev_id},
        json={
            "sources": [
                {
                    "client_source_id": src_id,
                    "platform": "WHATSAPP",
                    "display_name": group_name,
                    "is_monitored": True,
                    "llm_processing_allowed": True,
                }
            ]
        },
    )
    assert resp.status_code == 200
    return dev_id, src_id


async def test_batch_ingestion_idempotency_cross_source_dedup_and_short_replies(client, db_session_factory):
    dev_a, src_a = await _setup_user_with_source(client, "token-user-a", "AI Internships")
    headers_a = {"Authorization": "Bearer token-user-a", "X-Device-Id": dev_a}

    msg1_client_id = str(uuid4())
    msg1_fp = _fp("AI Internships|Alice|Apply at https://example.com|2026-12-07T10:30:14Z")

    # 1. Initial upload
    res1 = await client.post(
        "/api/v1/messages/batch",
        headers=headers_a,
        json={
            "batch_id": str(uuid4()),
            "items": [
                {
                    "client_message_id": msg1_client_id,
                    "client_source_id": src_a,
                    "sender_name": "Alice",
                    "message_text": "Apply at https://example.com",
                    "normalized_text": "Apply at https://example.com",
                    "source_type": "NOTIFICATION",
                    "source_package": "com.whatsapp",
                    "is_low_importance_channel": False,
                    "message_timestamp": "2026-12-07T10:30:14Z",
                    "captured_at": "2026-12-07T10:30:15Z",
                    "client_fingerprint": msg1_fp,
                }
            ],
        },
    )
    assert res1.status_code == 200
    item1 = res1.json()["results"][0]
    assert item1["status"] == "CREATED"
    remote_id_1 = item1["remote_id"]

    # Verify transactional outbox event created atomically
    async with db_session_factory() as s:
        outbox_rows = (await s.execute(select(OutboxEvent))).scalars().all()
        assert len(outbox_rows) == 1
        assert outbox_rows[0].event_type == "MESSAGE_INGESTED"
        assert outbox_rows[0].status == "PENDING"

    # 2. HTTP timeout retry with exact same client_message_id -> DUPLICATE with same remote_id
    retry_res = await client.post(
        "/api/v1/messages/batch",
        headers=headers_a,
        json={
            "batch_id": str(uuid4()),
            "items": [
                {
                    "client_message_id": msg1_client_id,
                    "client_source_id": src_a,
                    "sender_name": "Alice",
                    "message_text": "Apply at https://example.com",
                    "normalized_text": "Apply at https://example.com",
                    "source_type": "NOTIFICATION",
                    "message_timestamp": "2026-12-07T10:30:14Z",
                    "captured_at": "2026-12-07T10:30:15Z",
                    "client_fingerprint": msg1_fp,
                }
            ],
        },
    )
    assert retry_res.status_code == 200
    assert retry_res.json()["results"][0]["status"] == "DUPLICATE"
    assert retry_res.json()["results"][0]["remote_id"] == remote_id_1

    # 3. Cross-source chat export backfill at minute granularity (10:30:00Z vs 10:30:14Z) -> DUPLICATE
    export_res = await client.post(
        "/api/v1/messages/batch",
        headers=headers_a,
        json={
            "batch_id": str(uuid4()),
            "items": [
                {
                    "client_message_id": str(uuid4()),
                    "client_source_id": src_a,
                    "sender_name": "Alice",
                    "message_text": "Apply at https://example.com",
                    "normalized_text": "Apply at https://example.com",
                    "source_type": "CHAT_EXPORT",
                    "message_timestamp": "2026-12-07T10:30:00Z",
                    "captured_at": "2026-12-07T11:00:00Z",
                    "client_fingerprint": _fp("export-different-timestamp"),
                }
            ],
        },
    )
    assert export_res.status_code == 200
    assert export_res.json()["results"][0]["status"] == "DUPLICATE"
    assert export_res.json()["results"][0]["remote_id"] == remote_id_1

    # 4. Two legitimate identical short replies ("+1") within the SAME minute from same NOTIFICATION source -> BOTH CREATED
    short1 = await client.post(
        "/api/v1/messages/batch",
        headers=headers_a,
        json={
            "batch_id": str(uuid4()),
            "items": [
                {
                    "client_message_id": str(uuid4()),
                    "client_source_id": src_a,
                    "sender_name": "Bob",
                    "message_text": "+1",
                    "normalized_text": "+1",
                    "source_type": "NOTIFICATION",
                    "message_timestamp": "2026-12-07T10:31:05Z",
                    "captured_at": "2026-12-07T10:31:05Z",
                    "client_fingerprint": _fp("short-reply-10:31:05"),
                },
                {
                    "client_message_id": str(uuid4()),
                    "client_source_id": src_a,
                    "sender_name": "Bob",
                    "message_text": "+1",
                    "normalized_text": "+1",
                    "source_type": "NOTIFICATION",
                    "message_timestamp": "2026-12-07T10:31:20Z",
                    "captured_at": "2026-12-07T10:31:20Z",
                    "client_fingerprint": _fp("short-reply-10:31:20"),
                },
            ],
        },
    )
    assert short1.status_code == 200
    assert [r["status"] for r in short1.json()["results"]] == ["CREATED", "CREATED"]

    # 5. Cursor pagination on GET /api/v1/messages (3 messages total -> page size 2 + page 2 of size 1)
    page1 = await client.get("/api/v1/messages?limit=2", headers={"Authorization": "Bearer token-user-a"})
    assert page1.status_code == 200
    assert len(page1.json()["items"]) == 2
    cursor = page1.json()["next_cursor"]
    assert cursor is not None

    page2 = await client.get(f"/api/v1/messages?limit=2&cursor={cursor}", headers={"Authorization": "Bearer token-user-a"})
    assert page2.status_code == 200
    assert len(page2.json()["items"]) == 1
    assert page2.json()["next_cursor"] is None

    # 6. Collection diagnostics endpoint records sanitized events
    diag = await client.post(
        "/api/v1/collection-events",
        headers=headers_a,
        json={
            "events": [
                {
                    "client_source_id": src_a,
                    "event_type": "LOW_IMPORTANCE_CHANNEL",
                    "details_code": "IMPORTANCE_LOW_CAPTURED",
                    "metadata": {"importance": 2},
                    "occurred_at": "2026-12-07T10:31:25Z",
                }
            ]
        },
    )
    assert diag.status_code == 200
    assert diag.json()["recorded"] == 1


async def test_partial_batch_failure_tenant_isolation_and_deleted_source(client):
    dev_a, src_a = await _setup_user_with_source(client, "token-user-a", "Shared Group Name")
    dev_b, _src_b = await _setup_user_with_source(client, "token-user-b", "Shared Group Name")
    headers_a = {"Authorization": "Bearer token-user-a", "X-Device-Id": dev_a}
    headers_b = {"Authorization": "Bearer token-user-b", "X-Device-Id": dev_b}

    bad_msg_id = str(uuid4())
    good_msg_id = str(uuid4())

    # Batch has 1 malformed item + 1 valid item -> valid item succeeds
    partial = await client.post(
        "/api/v1/messages/batch",
        headers=headers_a,
        json={
            "batch_id": str(uuid4()),
            "items": [
                {
                    "client_message_id": bad_msg_id,
                    "client_source_id": src_a,
                    "sender_name": "Alice",
                    "message_text": "bad",
                    "source_type": "NOTIFICATION",
                    "message_timestamp": "2026-12-07T10:00:00Z",
                    "captured_at": "2026-12-07T10:00:00Z",
                    "client_fingerprint": "not-a-sha256",
                },
                {
                    "client_message_id": good_msg_id,
                    "client_source_id": src_a,
                    "sender_name": "Alice",
                    "message_text": "Valid scholarship announcement",
                    "source_type": "NOTIFICATION",
                    "message_timestamp": "2026-12-07T10:00:05Z",
                    "captured_at": "2026-12-07T10:00:05Z",
                    "client_fingerprint": _fp("valid-msg-a"),
                },
            ],
        },
    )
    assert partial.status_code == 200
    assert partial.json()["results"][0]["status"] == "VALIDATION_ERROR"
    assert partial.json()["results"][1]["status"] == "CREATED"

    # User B cannot upload into User A's source_id and sees 0 messages from User A
    cross_upload = await client.post(
        "/api/v1/messages/batch",
        headers=headers_b,
        json={
            "batch_id": str(uuid4()),
            "items": [
                {
                    "client_message_id": str(uuid4()),
                    "client_source_id": src_a,
                    "sender_name": "Eve",
                    "message_text": "Cross tenant attempt",
                    "source_type": "NOTIFICATION",
                    "message_timestamp": "2026-12-07T10:01:00Z",
                    "captured_at": "2026-12-07T10:01:00Z",
                    "client_fingerprint": _fp("eve-cross"),
                }
            ],
        },
    )
    assert cross_upload.status_code == 200
    assert cross_upload.json()["results"][0]["status"] == "REJECTED_UNAUTHORIZED_SOURCE"

    list_b = await client.get("/api/v1/messages", headers={"Authorization": "Bearer token-user-b"})
    assert list_b.status_code == 200
    assert list_b.json()["items"] == []

    # Delete source A -> uploading to deleted source returns REJECTED_SOURCE_DELETED
    await client.delete(f"/api/v1/sources/{src_a}", headers={"Authorization": "Bearer token-user-a"})
    after_del = await client.post(
        "/api/v1/messages/batch",
        headers=headers_a,
        json={
            "batch_id": str(uuid4()),
            "items": [
                {
                    "client_message_id": str(uuid4()),
                    "client_source_id": src_a,
                    "sender_name": "Alice",
                    "message_text": "Stale offline upload",
                    "source_type": "NOTIFICATION",
                    "message_timestamp": "2026-12-07T10:02:00Z",
                    "captured_at": "2026-12-07T10:02:00Z",
                    "client_fingerprint": _fp("stale-upload"),
                }
            ],
        },
    )
    assert after_del.status_code == 200
    assert after_del.json()["results"][0]["status"] == "REJECTED_SOURCE_DELETED"


async def test_request_body_over_1mb_rejected(client):
    dev_a, _ = await _setup_user_with_source(client, "token-user-a")
    huge = "x" * 1_100_000
    resp = await client.post(
        "/api/v1/messages/batch",
        headers={"Authorization": "Bearer token-user-a", "X-Device-Id": dev_a, "Content-Type": "application/json"},
        content=f'{{"batch_id":"{uuid4()}","items":[{{"pad":"{huge}"}}]}}',
    )
    assert resp.status_code == 413
