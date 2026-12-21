from datetime import UTC, datetime, timedelta
from hashlib import sha256
from typing import Any
from uuid import uuid4

from sqlalchemy import select

from app.core.config import Settings
from app.db.models import KnowledgeItem, KnowledgeSource, Message, Source, SourcePermission, User
from app.intelligence.candidate_detector import detect_candidate
from app.intelligence.llm.base import LLMExtractionResult, LLMProvider, TokenBudgetTracker
from app.intelligence.normalizer import normalize_message, scrub_pii_for_llm
from app.intelligence.pipeline import IntelligencePipeline
from app.intelligence.schemas import BundleMessageView, CategoryType
from app.intelligence.validator import validate_knowledge


class RecordingMockLLMProvider(LLMProvider):
    def __init__(self, payload: dict[str, Any], tokens: tuple[int, int] = (200, 80)) -> None:
        self.payload = payload
        self.tokens = tokens
        self.calls: list[list[dict[str, Any]]] = []

    async def extract(
        self,
        messages: list[dict[str, Any]],
        schema: dict[str, Any],
        prompt_version: str,
        timeout_seconds: float = 30.0,
        category_hint: CategoryType = "JOB_INTERNSHIP",
    ) -> LLMExtractionResult:
        self.calls.append(messages)
        return LLMExtractionResult(
            parsed_payload=self.payload,
            raw_text="{}",
            provider="openrouter",
            model_id="mock/flash",
            input_tokens=self.tokens[0],
            output_tokens=self.tokens[1],
            estimated_cost_usd=0.00005,
            latency_ms=42,
            schema_valid=True,
        )


def _fp(val: str) -> str:
    return sha256(val.encode("utf-8")).hexdigest()


def test_normalizer_and_pii_scrubbing_preserves_stipend_and_strips_phone():
    ts = datetime(2026, 12, 7, 10, 0, tzinfo=UTC)  # Monday
    msg = (
        "AI Intern at Acme Labs! Stipend is ₹15,000/month. "
        "Apply by next Friday at https://jobs.acme.ai/intern?utm_source=wa&ref=grp "
        "or call +91 98765 43210."
    )
    sig = normalize_message(msg, ts)
    assert sig.urls[0].normalized_url == "https://jobs.acme.ai/intern"
    assert sig.urls[0].url_host_path == "jobs.acme.ai/intern"
    assert "Acme Labs" in sig.organizations
    assert any("15,000" in c for c in sig.compensations)
    assert sig.deadlines[0].is_relative is True
    assert sig.deadlines[0].deadline_utc.date() == datetime(2026, 12, 18, tzinfo=UTC).date()
    assert sig.phones_found == 1

    redacted = scrub_pii_for_llm(
        [
            BundleMessageView(
                id=uuid4(),
                source_id=uuid4(),
                sender_name="+91 98765 43210",
                message_text=msg,
                normalized_text=msg,
                message_timestamp=ts,
                captured_at=ts,
            )
        ]
    )
    assert redacted[0].sender_alias == "Sender_1"
    assert "+91 98765" not in redacted[0].text
    assert "[PHONE_REDACTED]" in redacted[0].text
    assert "15,000" in redacted[0].text


def test_candidate_detector_distinguishes_opportunities_from_chatter():
    now = datetime(2026, 12, 10, 9, 0, tzinfo=UTC)
    chatter = detect_candidate("Good morning everyone! Happy birthday Rahul 🎉", now)
    assert chatter.is_candidate is False
    assert chatter.candidate_reasons == []

    job = detect_candidate(
        "Hiring Backend Intern at ZetaCorp for 2026 batch B.Tech students. Apply before 20 Dec 2026 https://forms.gle/xyz",
        now,
    )
    assert job.is_candidate is True
    assert job.predicted_category == "JOB_INTERNSHIP"
    assert "OPPORTUNITY_KEYWORD:JOB_INTERNSHIP" in job.candidate_reasons
    assert "ACTION_PHRASE" in job.candidate_reasons
    assert "APPLICATION_URL" in job.candidate_reasons
    assert "DEADLINE_EXPRESSION" in job.candidate_reasons
    assert "ELIGIBILITY_PHRASE" in job.candidate_reasons


async def test_fragmented_conversation_groups_and_respects_llm_consent_flag(db_session_factory):
    base_ts = datetime(2026, 12, 7, 11, 0, tzinfo=UTC)

    async with db_session_factory() as s, s.begin():
        user = User(firebase_uid="uid-intel-1", status="ACTIVE")
        s.add(user)
        await s.flush()

        src_no_llm = Source(
            user_id=user.id,
            client_source_id=uuid4(),
            platform="WHATSAPP",
            display_name="Campus Placements",
            normalized_name="campus placements",
        )
        src_with_llm = Source(
            user_id=user.id,
            client_source_id=uuid4(),
            platform="WHATSAPP",
            display_name="AI Opportunities",
            normalized_name="ai opportunities",
        )
        s.add_all([src_no_llm, src_with_llm])
        await s.flush()
        s.add_all(
            [
                SourcePermission(user_id=user.id, source_id=src_no_llm.id, llm_processing_allowed=False),
                SourcePermission(user_id=user.id, source_id=src_with_llm.id, llm_processing_allowed=True),
            ]
        )

        # Fragmented 5-message opportunity + unrelated chatter on non-LLM source
        texts = [
            ("Alice", "We have opened applications for AI interns.", 0),
            ("Bob", "Can third-year students apply?", 90),
            ("Alice", "Only final-year students.", 150),
            ("Alice", "The stipend is 15,000 per month.", 210),
            ("Alice", "Registration closes next Friday.", 270),
            ("+91 99999 88888", "Happy birthday everyone!", 1800),
        ]
        msg_rows = []
        for idx, (sender, txt, offset_sec) in enumerate(texts):
            m = Message(
                user_id=user.id,
                source_id=src_no_llm.id,
                client_message_id=uuid4(),
                sender_name=sender,
                message_text=txt,
                normalized_text=txt,
                source_type="NOTIFICATION",
                message_timestamp=base_ts + timedelta(seconds=offset_sec),
                captured_at=base_ts + timedelta(seconds=offset_sec + 1),
                client_fingerprint=_fp(f"frag_{idx}"),
                minute_bucket_hash=_fp(f"mb_{idx}"),
            )
            s.add(m)
            msg_rows.append(m)

        # Fragmented message missing critical fields on LLM-consented source -> triggers LLM
        llm_msg = Message(
            user_id=user.id,
            source_id=src_with_llm.id,
            client_message_id=uuid4(),
            sender_name="+91 98765 43210",
            message_text="Hey folks, our team at OrionAI has an opening soon, ping +91 98765 43210 for internship details.",
            normalized_text="Hey folks, our team at OrionAI has an opening soon, ping +91 98765 43210 for internship details.",
            source_type="NOTIFICATION",
            message_timestamp=base_ts,
            captured_at=base_ts,
            client_fingerprint=_fp("llm_msg_1"),
            minute_bucket_hash=_fp("mb_llm_1"),
        )
        s.add(llm_msg)
        await s.flush()

        user_id = user.id
        anchor_id = msg_rows[0].id
        chatter_id = msg_rows[-1].id
        llm_msg_id = llm_msg.id

    mock_llm = RecordingMockLLMProvider(
        payload={
            "organization": "OrionAI",
            "role": "ML Research Intern",
            "employment_type": "INTERNSHIP",
            "eligibility": None,
            "skills": ["python"],
            "compensation": None,
            "location": "Remote",
            "application_url": "https://hallucinated-link.example/apply",  # Should be rejected by validator!
            "deadline_iso": None,
            "summary": "OrionAI internship opening shared by team member.",
            "unknown_fields": ["deadline_iso", "compensation"],
            "supporting_message_ids": [str(llm_msg_id)],
        }
    )
    pipeline = IntelligencePipeline(
        settings=Settings(redis_url="memory://"),
        llm_provider=mock_llm,
        budget_tracker=TokenBudgetTracker("memory://"),
        reference_now=base_ts,
    )

    # 1. Process fragmented anchor on llm_processing_allowed=False source -> zero LLM calls!
    async with db_session_factory() as s, s.begin():
        anchor = (await s.execute(select(Message).where(Message.id == anchor_id))).scalar_one()
        chatter = (await s.execute(select(Message).where(Message.id == chatter_id))).scalar_one()
        out_frag = await pipeline.process_message(s, user_id, anchor)
        out_chat = await pipeline.process_message(s, user_id, chatter)

    assert len(mock_llm.calls) == 0
    assert out_frag.status == "PROCESSED"
    assert out_frag.used_llm is False
    assert out_chat.status == "STORED_NON_CANDIDATE"

    async with db_session_factory() as s:
        ki = (await s.execute(select(KnowledgeItem).where(KnowledgeItem.id == out_frag.knowledge_item_id))).scalar_one()
        srcs = (
            await s.execute(select(KnowledgeSource).where(KnowledgeSource.knowledge_item_id == ki.id))
        ).scalars().all()
        assert ki.category == "JOB_INTERNSHIP"
        assert ki.validation_quality in ("PARTIAL", "VERIFIED")
        assert ki.deadline_at is not None
        assert "15,000" in (ki.category_attributes.get("compensation") or "")
        assert "final-year" in (ki.category_attributes.get("eligibility") or "").lower()
        assert len(srcs) == 5  # All 5 conversational messages linked cleanly

    # 2. Process incomplete message on llm_processing_allowed=True source -> scrubbed PII sent, hallucinated URL rejected
    async with db_session_factory() as s, s.begin():
        m_llm = (await s.execute(select(Message).where(Message.id == llm_msg_id))).scalar_one()
        out_llm = await pipeline.process_message(s, user_id, m_llm)

    assert len(mock_llm.calls) == 1
    sent_payload = mock_llm.calls[0][0]
    assert sent_payload["sender_alias"] == "Sender_1"
    assert "98765" not in sent_payload["text"]
    assert "[PHONE_REDACTED]" in sent_payload["text"]
    assert out_llm.used_llm is True

    async with db_session_factory() as s:
        ki2 = (await s.execute(select(KnowledgeItem).where(KnowledgeItem.id == out_llm.knowledge_item_id))).scalar_one()
        assert ki2.organization == "OrionAI"
        assert ki2.category_attributes.get("role") == "ML Research Intern"
        assert ki2.url is None  # Hallucinated URL rejected deterministically by validator!
        assert "url" in ki2.unknown_fields


async def test_duplicate_merge_update_history_and_expired_deadline_validation(db_session_factory):
    now = datetime(2026, 12, 10, 12, 0, tzinfo=UTC)

    async with db_session_factory() as s, s.begin():
        user = User(firebase_uid="uid-dup-merge", status="ACTIVE")
        s.add(user)
        await s.flush()

        s1 = Source(user_id=user.id, client_source_id=uuid4(), display_name="Group One", normalized_name="group one")
        s2 = Source(user_id=user.id, client_source_id=uuid4(), display_name="Group Two", normalized_name="group two")
        s.add_all([s1, s2])
        await s.flush()

        m1 = Message(
            user_id=user.id,
            source_id=s1.id,
            client_message_id=uuid4(),
            sender_name="Alice",
            message_text="Hiring Data Science Intern at NovaLabs apply at https://jobs.novalabs.io/ds by 2026-12-20",
            normalized_text="Hiring Data Science Intern at NovaLabs apply at https://jobs.novalabs.io/ds by 2026-12-20",
            source_type="NOTIFICATION",
            message_timestamp=now,
            captured_at=now,
            client_fingerprint=_fp("dup1"),
            minute_bucket_hash=_fp("mb_dup1"),
        )
        # Forward in Group Two with an updated extended deadline
        m2 = Message(
            user_id=user.id,
            source_id=s2.id,
            client_message_id=uuid4(),
            sender_name="Bob",
            message_text="FWD: Hiring Data Science Intern at NovaLabs! Deadline extended to 2026-12-28 https://jobs.novalabs.io/ds",
            normalized_text="FWD: Hiring Data Science Intern at NovaLabs! Deadline extended to 2026-12-28 https://jobs.novalabs.io/ds",
            source_type="NOTIFICATION",
            message_timestamp=now + timedelta(hours=3),
            captured_at=now + timedelta(hours=3),
            client_fingerprint=_fp("dup2"),
            minute_bucket_hash=_fp("mb_dup2"),
        )
        s.add_all([m1, m2])
        await s.flush()
        user_id, m1_id, m2_id = user.id, m1.id, m2.id

    pipeline = IntelligencePipeline(
        settings=Settings(redis_url="memory://"),
        llm_provider=None,
        reference_now=now,
    )

    async with db_session_factory() as s, s.begin():
        row1 = (await s.execute(select(Message).where(Message.id == m1_id))).scalar_one()
        row2 = (await s.execute(select(Message).where(Message.id == m2_id))).scalar_one()
        out1 = await pipeline.process_message(s, user_id, row1)
        out2 = await pipeline.process_message(s, user_id, row2)

    assert out1.action == "CREATED"
    assert out2.action in ("UPDATED", "MERGED")
    assert out1.knowledge_item_id == out2.knowledge_item_id

    async with db_session_factory() as s:
        ki = (await s.execute(select(KnowledgeItem).where(KnowledgeItem.id == out1.knowledge_item_id))).scalar_one()
        srcs = (
            await s.execute(select(KnowledgeSource).where(KnowledgeSource.knowledge_item_id == ki.id))
        ).scalars().all()
        assert len(srcs) == 2
        assert ki.deadline_at.date().isoformat() == "2026-12-28"
        assert any(diff["field"] == "deadline_at" for diff in ki.update_history)

    # Check deadline earlier than message_timestamp validation rule
    bundle = BundleMessageView(
        id=m1_id,
        source_id=uuid4(),
        sender_name="A",
        message_text="Internship deadline 2026-12-01",
        normalized_text="Internship deadline 2026-12-01",
        message_timestamp=now,
        captured_at=now,
    )
    from app.intelligence.deterministic_extractor import extract_deterministic
    from app.intelligence.schemas import ContextBundle

    cb = ContextBundle(
        user_id=user_id,
        source_id=bundle.source_id,
        primary_message_id=bundle.id,
        supporting_message_ids=[bundle.id],
        messages=[bundle],
    )
    validated = validate_knowledge(extract_deterministic(cb), cb, reference_now=now)
    assert validated.status == "EXPIRED"
    assert "deadline_precedes_message" in validated.grounding_rejections
