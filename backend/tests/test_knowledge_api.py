from datetime import UTC, datetime, timedelta
from hashlib import sha256
from uuid import uuid4

from sqlalchemy import select

from app.db.models import (
    KnowledgeItem,
    KnowledgeSource,
    Message,
    Notification,
    Source,
    User,
)
from app.modules.knowledge.service import expire_overdue_knowledge_items


def _fp(val: str) -> str:
    return sha256(val.encode("utf-8")).hexdigest()


async def _seed_knowledge_corpus(db_session_factory):
    now = datetime.now(UTC)
    async with db_session_factory() as s, s.begin():
        ua = User(firebase_uid="firebase-uid-a", email="alice@example.com", status="ACTIVE")
        ub = User(firebase_uid="firebase-uid-b", email="bob@example.com", status="ACTIVE")
        s.add_all([ua, ub])
        await s.flush()

        sa_src = Source(
            user_id=ua.id,
            client_source_id=uuid4(),
            display_name="Placements 2026",
            normalized_name="placements 2026",
        )
        sb_src = Source(
            user_id=ub.id,
            client_source_id=uuid4(),
            display_name="Bob Group",
            normalized_name="bob group",
        )
        s.add_all([sa_src, sb_src])
        await s.flush()

        m_a1 = Message(
            user_id=ua.id,
            source_id=sa_src.id,
            client_message_id=uuid4(),
            sender_name="Coordinator",
            message_text="Backend Python Intern at CloudGrid due 20 Dec https://jobs.cloudgrid.dev",
            normalized_text="Backend Python Intern at CloudGrid due 20 Dec https://jobs.cloudgrid.dev",
            source_type="NOTIFICATION",
            message_timestamp=now - timedelta(hours=2),
            captured_at=now - timedelta(hours=2),
            client_fingerprint=_fp("m_a1"),
            minute_bucket_hash=_fp("mb_a1"),
            processing_status="PROCESSED",
        )
        m_a2 = Message(
            user_id=ua.id,
            source_id=sa_src.id,
            client_message_id=uuid4(),
            sender_name="Coordinator",
            message_text="Stipend is 25,000/month, final year students only",
            normalized_text="Stipend is 25,000/month, final year students only",
            source_type="NOTIFICATION",
            message_timestamp=now - timedelta(hours=1),
            captured_at=now - timedelta(hours=1),
            client_fingerprint=_fp("m_a2"),
            minute_bucket_hash=_fp("mb_a2"),
            processing_status="PROCESSED",
        )
        s.add_all([m_a1, m_a2])
        await s.flush()

        ki_job = KnowledgeItem(
            user_id=ua.id,
            category="JOB_INTERNSHIP",
            subcategory="INTERNSHIP",
            title="Backend Python Intern at CloudGrid",
            summary="Backend internship at CloudGrid with 25,000/month stipend.",
            organization="CloudGrid",
            location="Remote",
            deadline_at=now + timedelta(days=3),
            url="https://jobs.cloudgrid.dev",
            status="ACTIVE",
            validation_quality="VERIFIED",
            category_attributes={"compensation": "25,000/month", "eligibility": "Final-year students", "role": "Backend Python Intern"},
            unknown_fields=[],
            canonical_hash=_fp("ki_job"),
            update_history=[{"changed_at": now.isoformat(), "field": "compensation", "old_value": None, "new_value": "25,000/month"}],
        )
        ki_overdue = KnowledgeItem(
            user_id=ua.id,
            category="HACKATHON_EVENT",
            subcategory="HACKATHON",
            title="Past Campus Hack",
            summary="Expired hackathon.",
            organization="Campus",
            deadline_at=now - timedelta(days=2),
            status="ACTIVE",
            validation_quality="PARTIAL",
            canonical_hash=_fp("ki_overdue"),
        )
        ki_resource = KnowledgeItem(
            user_id=ua.id,
            category="LEARNING_RESOURCE",
            subcategory="COURSE",
            title="Free RAG Engineering Guide",
            summary="Comprehensive RAG architecture guide.",
            url="https://docs.example.org/rag",
            status="ACTIVE",
            validation_quality="VERIFIED",
            canonical_hash=_fp("ki_res"),
            updated_at=now - timedelta(minutes=10),
        )
        ki_bob = KnowledgeItem(
            user_id=ub.id,
            category="JOB_INTERNSHIP",
            title="Secret Bob Opportunity",
            summary="Should stay isolated to Bob",
            canonical_hash=_fp("ki_bob"),
        )
        s.add_all([ki_job, ki_overdue, ki_resource, ki_bob])
        await s.flush()

        s.add_all(
            [
                KnowledgeSource(
                    knowledge_item_id=ki_job.id,
                    message_id=m_a1.id,
                    user_id=ua.id,
                    source_id=sa_src.id,
                    contribution_type="PRIMARY",
                ),
                KnowledgeSource(
                    knowledge_item_id=ki_job.id,
                    message_id=m_a2.id,
                    user_id=ua.id,
                    source_id=sa_src.id,
                    contribution_type="CONTEXT_REPLY",
                ),
            ]
        )
        return ua.id, ki_job.id, ki_overdue.id, ki_resource.id, ki_bob.id


async def test_knowledge_feed_search_detail_provenance_and_isolation(client, db_session_factory):
    ua_id, ki_job_id, ki_overdue_id, ki_res_id, ki_bob_id = await _seed_knowledge_corpus(db_session_factory)
    headers_a = {"Authorization": "Bearer token-user-a"}
    headers_b = {"Authorization": "Bearer token-user-b"}

    # Lifecycle job expires overdue hackathon while leaving learning resource ACTIVE
    async with db_session_factory() as s, s.begin():
        expired_count = await expire_overdue_knowledge_items(s, user_id=ua_id)
        assert expired_count == 1

    # Feed returns User A's active items with provenance counts (excludes Bob & expired hackathon)
    feed = await client.get("/api/v1/knowledge/feed?limit=1", headers=headers_a)
    assert feed.status_code == 200
    body1 = feed.json()
    assert len(body1["items"]) == 1
    assert body1["next_cursor"] is not None

    feed2 = await client.get(f"/api/v1/knowledge/feed?limit=5&cursor={body1['next_cursor']}", headers=headers_a)
    assert feed2.status_code == 200
    all_ids = [i["id"] for i in body1["items"]] + [i["id"] for i in feed2.json()["items"]]
    assert str(ki_job_id) in all_ids
    assert str(ki_res_id) in all_ids
    assert str(ki_overdue_id) not in all_ids
    assert str(ki_bob_id) not in all_ids

    # Search with query + category + include_messages=true
    search = await client.get(
        "/api/v1/search?q=CloudGrid&category=JOB_INTERNSHIP&include_messages=true",
        headers=headers_a,
    )
    assert search.status_code == 200
    sbody = search.json()
    assert len(sbody["items"]) == 1
    assert sbody["items"][0]["id"] == str(ki_job_id)
    assert sbody["items"][0]["source_count"] == 2
    assert sbody["items"][0]["source_names"] == ["Placements 2026"]
    assert len(sbody["matching_messages"]) == 1

    # Detail returns full provenance & update_history; User B gets 404
    detail_a = await client.get(f"/api/v1/knowledge/{ki_job_id}", headers=headers_a)
    assert detail_a.status_code == 200
    dbody = detail_a.json()
    assert len(dbody["sources"]) == 2
    assert dbody["sources"][0]["contribution_type"] == "PRIMARY"
    assert dbody["sources"][1]["contribution_type"] == "CONTEXT_REPLY"
    assert len(dbody["update_history"]) == 1

    detail_b = await client.get(f"/api/v1/knowledge/{ki_job_id}", headers=headers_b)
    assert detail_b.status_code == 404


async def test_saved_items_reminders_and_feedback_workflow(client, db_session_factory):
    _ua_id, ki_job_id, _over, _res, _bob = await _seed_knowledge_corpus(db_session_factory)
    headers_a = {"Authorization": "Bearer token-user-a"}
    headers_b = {"Authorization": "Bearer token-user-b"}
    reminder_ts = (datetime.now(UTC) + timedelta(days=1)).isoformat()

    # Cross-tenant save blocked
    bad_save = await client.put(
        f"/api/v1/saved/{ki_job_id}",
        headers=headers_b,
        json={"notes": "Steal", "reminder_at": reminder_ts},
    )
    assert bad_save.status_code == 404

    # Save with note and reminder creates SavedItem + pending DEADLINE_REMINDER Notification
    save_resp = await client.put(
        f"/api/v1/saved/{ki_job_id}",
        headers=headers_a,
        json={"notes": "Prepare FastAPI resume", "reminder_at": reminder_ts},
    )
    assert save_resp.status_code == 200
    assert save_resp.json()["notes"] == "Prepare FastAPI resume"
    assert save_resp.json()["item"]["is_saved"] is True

    saved_list = await client.get("/api/v1/saved", headers=headers_a)
    assert saved_list.status_code == 200
    assert len(saved_list.json()["items"]) == 1

    async with db_session_factory() as s:
        notifs = (await s.execute(select(Notification).where(Notification.knowledge_item_id == ki_job_id))).scalars().all()
        assert len(notifs) == 1
        assert notifs[0].delivery_status == "PENDING"

    # Submit USEFUL then EXPIRED feedback
    fb_ok = await client.post(
        f"/api/v1/knowledge/{ki_job_id}/feedback",
        headers=headers_a,
        json={"feedback_type": "USEFUL", "details": {"reason": "great_fit"}},
    )
    assert fb_ok.status_code == 200

    fb_exp = await client.post(
        f"/api/v1/knowledge/{ki_job_id}/feedback",
        headers=headers_a,
        json={"feedback_type": "EXPIRED", "details": {}},
    )
    assert fb_exp.status_code == 200

    detail = await client.get(f"/api/v1/knowledge/{ki_job_id}", headers=headers_a)
    assert detail.json()["status"] == "EXPIRED"
    assert len(detail.json()["user_feedback"]) == 2

    # Unsave removes SavedItem & cancels pending reminder
    del_resp = await client.delete(f"/api/v1/saved/{ki_job_id}", headers=headers_a)
    assert del_resp.status_code == 200
    assert del_resp.json()["removed"] is True

    async with db_session_factory() as s:
        notifs = (await s.execute(select(Notification).where(Notification.knowledge_item_id == ki_job_id))).scalars().all()
        assert len(notifs) == 0
