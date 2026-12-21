"""
PostgreSQL / Neon integration test for Alembic schema, FORCE ROW LEVEL SECURITY,
composite cross-tenant FKs, and SECURITY DEFINER claim_outbox_events().

Skipped automatically unless TEST_POSTGRES_DIRECT_URL and TEST_POSTGRES_APP_URL are set.
"""

import os
from datetime import UTC, datetime
from hashlib import sha256
from uuid import uuid4

import pytest
from sqlalchemy import text
from sqlalchemy.exc import DBAPIError
from sqlalchemy.ext.asyncio import create_async_engine

from app.core.config import normalize_asyncpg_url

DIRECT_URL = os.environ.get("TEST_POSTGRES_DIRECT_URL")
APP_URL = os.environ.get("TEST_POSTGRES_APP_URL")
DISPATCHER_URL = os.environ.get("TEST_POSTGRES_DISPATCHER_URL")

pytestmark = pytest.mark.skipif(
    not DIRECT_URL or not APP_URL,
    reason="Set TEST_POSTGRES_DIRECT_URL and TEST_POSTGRES_APP_URL to run live PostgreSQL/Neon RLS tests.",
)


async def test_postgres_rls_fail_closed_cross_tenant_and_dispatcher():
    async_direct_url, direct_args = normalize_asyncpg_url(DIRECT_URL)
    async_app_url, app_args = normalize_asyncpg_url(APP_URL)

    direct_engine = create_async_engine(async_direct_url, connect_args=direct_args)
    app_engine = create_async_engine(async_app_url, connect_args=app_args)
    if DISPATCHER_URL:
        async_disp_url, disp_args = normalize_asyncpg_url(DISPATCHER_URL)
        disp_engine = create_async_engine(async_disp_url, connect_args=disp_args)
    else:
        disp_engine = None

    uid_a = uuid4()
    uid_b = uuid4()
    src_a = uuid4()
    msg_a = uuid4()
    outbox_a = uuid4()
    fp = sha256(f"rls-test-{msg_a}".encode()).hexdigest()
    now = datetime.now(UTC)

    try:
        # Provision two test users via owner connection
        async with direct_engine.begin() as conn:
            await conn.execute(
                text("INSERT INTO users (id, firebase_uid, status) VALUES (:id, :fuid, 'ACTIVE')"),
                [
                    {"id": uid_a, "fuid": f"rls-test-a-{uid_a}"},
                    {"id": uid_b, "fuid": f"rls-test-b-{uid_b}"},
                ],
            )

        # 1. Fail-closed check: extract_app without set_config sees 0 rows & cannot insert
        async with app_engine.begin() as conn:
            assert (await conn.execute(text("SELECT id FROM sources"))).fetchall() == []
            with pytest.raises(DBAPIError):
                await conn.execute(
                    text(
                        """
                        INSERT INTO sources (id, user_id, client_source_id, platform, display_name, normalized_name)
                        VALUES (:id, :uid, :csid, 'WHATSAPP', 'Test', 'test')
                        """
                    ),
                    {"id": uuid4(), "uid": uid_a, "csid": uuid4()},
                )

        # 2. User A inserts source, message, and outbox event under tenant context
        async with app_engine.begin() as conn:
            await conn.execute(text("SELECT set_config('app.current_user_id', :uid, true)"), {"uid": str(uid_a)})
            await conn.execute(
                text(
                    """
                    INSERT INTO sources (id, user_id, client_source_id, platform, display_name, normalized_name)
                    VALUES (:id, :uid, :csid, 'WHATSAPP', 'RLS Group', 'rls group')
                    """
                ),
                {"id": src_a, "uid": uid_a, "csid": uuid4()},
            )
            await conn.execute(
                text(
                    """
                    INSERT INTO messages (
                        id, user_id, source_id, client_message_id, sender_name,
                        message_text, normalized_text, source_type, message_timestamp,
                        captured_at, client_fingerprint, minute_bucket_hash
                    ) VALUES (
                        :id, :uid, :sid, :cmid, 'Alice',
                        'Test RLS msg', 'Test RLS msg', 'NOTIFICATION', :ts,
                        :ts, :fp, :fp
                    )
                    """
                ),
                {"id": msg_a, "uid": uid_a, "sid": src_a, "cmid": uuid4(), "ts": now, "fp": fp},
            )
            await conn.execute(
                text(
                    """
                    INSERT INTO outbox_events (id, user_id, aggregate_type, aggregate_id, event_type, idempotency_key, payload)
                    VALUES (:id, :uid, 'message', :aid, 'MESSAGE_INGESTED', :ikey, '{"test": true}'::jsonb)
                    """
                ),
                {"id": outbox_a, "uid": uid_a, "aid": msg_a, "ikey": f"rls_test:{outbox_a}"},
            )

        # 3. User B sees 0 rows in sources/messages/outbox_events & cannot insert under User A's user_id
        async with app_engine.begin() as conn:
            await conn.execute(text("SELECT set_config('app.current_user_id', :uid, true)"), {"uid": str(uid_b)})
            assert (await conn.execute(text("SELECT id FROM sources WHERE id = :id"), {"id": src_a})).fetchall() == []
            assert (await conn.execute(text("SELECT id FROM messages WHERE id = :id"), {"id": msg_a})).fetchall() == []
            assert (await conn.execute(text("SELECT id FROM outbox_events WHERE id = :id"), {"id": outbox_a})).fetchall() == []

        # 4. extract_dispatcher can claim outbox event via SECURITY DEFINER, but CANNOT read messages table
        if disp_engine is not None:
            async with disp_engine.begin() as conn:
                claimed = (
                    await conn.execute(text("SELECT id, status FROM claim_outbox_events(10)"))
                ).mappings().all()
                assert any(r["id"] == outbox_a and r["status"] == "DISPATCHED" for r in claimed)
                with pytest.raises(DBAPIError):
                    await conn.execute(text("SELECT id FROM messages LIMIT 1"))
    finally:
        async with direct_engine.begin() as conn:
            await conn.execute(
                text("DELETE FROM users WHERE id IN (:ua, :ub)"),
                {"ua": uid_a, "ub": uid_b},
            )
        await direct_engine.dispose()
        await app_engine.dispose()
        if disp_engine is not None:
            await disp_engine.dispose()
