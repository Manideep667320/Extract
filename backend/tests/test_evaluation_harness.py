from datetime import UTC, datetime, timedelta

import pytest

from app.intelligence.evaluation.evaluator import (
    DatasetGovernanceError,
    run_benchmark,
    validate_dataset_governance,
)
from app.intelligence.evaluation.schemas import EvalMessageSample
from app.intelligence.llm.base import LLMExtractionResult, LLMProvider
from app.intelligence.schemas import CategoryType


class AblationStubLLMProvider(LLMProvider):
    async def extract(
        self,
        messages: list[dict],
        schema: dict,
        prompt_version: str,
        timeout_seconds: float = 30.0,
        category_hint: CategoryType = "JOB_INTERNSHIP",
    ) -> LLMExtractionResult:
        joined = " ".join(m["text"] for m in messages)
        return LLMExtractionResult(
            parsed_payload={
                "organization": "PixelLabs" if "PixelLabs" in joined else None,
                "role": "AI Intern",
                "employment_type": "INTERNSHIP",
                "eligibility": "Final-year students" if "final-year" in joined.lower() else None,
                "skills": [],
                "compensation": "15,000 per month" if "15,000" in joined else None,
                "location": None,
                "application_url": None,
                "deadline_iso": "2026-12-18T23:59:00Z" if "next Friday" in joined else None,
                "summary": "AI Intern opening.",
                "unknown_fields": [],
                "supporting_message_ids": [m["message_id"] for m in messages],
            },
            raw_text="{}",
            provider="openrouter",
            model_id="stub/flash",
            input_tokens=100,
            output_tokens=50,
            estimated_cost_usd=0.0001,
            latency_ms=20,
            schema_valid=True,
        )


def test_dataset_governance_rejects_raw_phone_and_split_leakage():
    ts = datetime(2026, 12, 7, 10, 0, tzinfo=UTC)
    unredacted = [
        EvalMessageSample(
            message_id="m1",
            source_group_id="g1",
            thread_id="t1",
            sender_alias="Sender_1",
            message_text="Contact +91 9876543210 for internship details",
            timestamp=ts,
            split="dev",
        )
    ]
    with pytest.raises(DatasetGovernanceError):
        validate_dataset_governance(unredacted)

    leaked = [
        EvalMessageSample(
            message_id="m1",
            source_group_id="g1",
            thread_id="t1",
            sender_alias="Sender_1",
            message_text="AI internship open",
            timestamp=ts,
            split="dev",
        ),
        EvalMessageSample(
            message_id="m2",
            source_group_id="g1",
            thread_id="t1",
            sender_alias="Sender_2",
            message_text="Stipend is 15000",
            timestamp=ts + timedelta(minutes=2),
            split="holdout",
        ),
    ]
    with pytest.raises(DatasetGovernanceError):
        validate_dataset_governance(leaked)


async def test_benchmark_separates_real_vs_synthetic_and_measures_context_gain():
    ts = datetime(2026, 12, 7, 10, 0, tzinfo=UTC)
    samples = [
        # Real holdout fragmented 3-message thread
        EvalMessageSample(
            message_id="r1",
            source_group_id="grp_placements",
            thread_id="th_1",
            sender_alias="Sender_1",
            message_text="PixelLabs opened applications for AI interns.",
            timestamp=ts,
            split="holdout",
            is_synthetic=False,
            is_useful_candidate=True,
            expected_category="JOB_INTERNSHIP",
            expected_cluster_id="cluster_ai",
            expected_canonical_group_id="opp_ai",
            expected_fields={
                "organization": "PixelLabs",
                "role": "AI Intern",
                "eligibility": "Final-year students",
                "deadline_date": "2026-12-18",
            },
        ),
        EvalMessageSample(
            message_id="r2",
            source_group_id="grp_placements",
            thread_id="th_1",
            sender_alias="Sender_2",
            message_text="Only final-year students.",
            timestamp=ts + timedelta(minutes=2),
            split="holdout",
            is_synthetic=False,
            is_useful_candidate=True,
            expected_category="JOB_INTERNSHIP",
            expected_cluster_id="cluster_ai",
            expected_canonical_group_id="opp_ai",
            expected_fields={"organization": "PixelLabs", "eligibility": "Final-year students"},
        ),
        EvalMessageSample(
            message_id="r3",
            source_group_id="grp_placements",
            thread_id="th_1",
            sender_alias="Sender_1",
            message_text="Registration closes next Friday.",
            timestamp=ts + timedelta(minutes=3),
            split="holdout",
            is_synthetic=False,
            is_useful_candidate=True,
            expected_category="JOB_INTERNSHIP",
            expected_cluster_id="cluster_ai",
            expected_canonical_group_id="opp_ai",
            expected_fields={"organization": "PixelLabs", "deadline_date": "2026-12-18"},
        ),
        # Real chatter negative
        EvalMessageSample(
            message_id="r4",
            source_group_id="grp_placements",
            thread_id="th_chat",
            sender_alias="Sender_3",
            message_text="Happy birthday everyone!",
            timestamp=ts + timedelta(minutes=45),
            split="holdout",
            is_synthetic=False,
            is_useful_candidate=False,
        ),
        # Synthetic sample (must stay excluded from real_message_count)
        EvalMessageSample(
            message_id="syn1",
            source_group_id="grp_synth",
            thread_id="th_s1",
            sender_alias="Sender_9",
            message_text="Synthetic edge case test for internship at BetaCorp https://beta.io/apply",
            timestamp=ts,
            split="holdout",
            is_synthetic=True,
            is_useful_candidate=True,
            expected_category="JOB_INTERNSHIP",
            expected_fields={"organization": "BetaCorp"},
        ),
    ]

    llm_stub = AblationStubLLMProvider()
    no_ctx = await run_benchmark(samples, mode="rules_plus_llm", split="holdout", llm_provider=llm_stub)
    with_ctx = await run_benchmark(samples, mode="rules_plus_context_plus_llm", split="holdout", llm_provider=llm_stub)

    assert no_ctx.real_message_count == 4
    assert no_ctx.synthetic_message_count == 1
    assert with_ctx.real_message_count == 4
    assert with_ctx.context_grouping_f1 > no_ctx.context_grouping_f1
    assert with_ctx.provenance_coverage == 1.0
    assert with_ctx.field_extraction_accuracy > no_ctx.field_extraction_accuracy
    assert with_ctx.synthetic_only_summary is not None
