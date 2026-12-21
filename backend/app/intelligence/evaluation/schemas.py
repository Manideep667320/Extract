from __future__ import annotations

from datetime import datetime
from typing import Any, Literal

from pydantic import BaseModel, Field

from app.intelligence.schemas import CategoryType

EvalSplit = Literal["dev", "holdout"]
BenchmarkMode = Literal["rules_only", "rules_plus_llm", "rules_plus_context_plus_llm"]


class EvalMessageSample(BaseModel):
    message_id: str
    source_group_id: str
    thread_id: str
    sender_alias: str
    message_text: str
    timestamp: datetime
    language: str = "en"
    split: EvalSplit
    is_synthetic: bool = False
    is_useful_candidate: bool = False
    expected_category: CategoryType = "OTHER"
    expected_fields: dict[str, Any] = Field(default_factory=dict)
    expected_cluster_id: str | None = None
    expected_canonical_group_id: str | None = None


class EvaluationReport(BaseModel):
    mode: BenchmarkMode
    split: str
    total_messages: int
    real_message_count: int
    synthetic_message_count: int
    candidate_precision: float
    candidate_recall: float
    candidate_f1: float
    context_grouping_f1: float
    field_extraction_accuracy: float
    per_field_accuracy: dict[str, float] = Field(default_factory=dict)
    duplicate_merge_accuracy: float
    provenance_coverage: float
    schema_compliance_rate: float
    groundedness_rate: float
    p95_latency_ms: float
    total_llm_cost_usd: float
    cost_per_validated_result_usd: float
    synthetic_only_summary: dict[str, float] | None = None
