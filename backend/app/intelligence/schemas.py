from __future__ import annotations

from datetime import datetime
from typing import Any, Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field

CategoryType = Literal[
    "JOB_INTERNSHIP",
    "REFERRAL_PLACEMENT",
    "HACKATHON_EVENT",
    "SCHOLARSHIP_PROGRAM",
    "LEARNING_RESOURCE",
    "TECH_KNOWLEDGE",
    "OTHER",
]

KnowledgeStatusType = Literal[
    "ACTIVE",
    "EXPIRED",
    "COMPLETED",
    "CANCELLED",
    "UNVERIFIED",
    "UNKNOWN",
]

ValidationQualityType = Literal["VERIFIED", "PARTIAL", "UNVERIFIED"]

SCHEMA_VERSION = "v1"
PROMPT_VERSION = "extract-v1.0"


class ExtractedUrl(BaseModel):
    raw_url: str
    normalized_url: str
    domain: str
    url_host_path: str
    is_application_domain: bool = False


class ParsedDeadline(BaseModel):
    raw_expression: str
    deadline_utc: datetime
    is_relative: bool = False
    is_ambiguous: bool = False


class NormalizedSignals(BaseModel):
    cleaned_text: str
    urls: list[ExtractedUrl] = Field(default_factory=list)
    emails: list[str] = Field(default_factory=list)
    phones_found: int = 0
    compensations: list[str] = Field(default_factory=list)
    eligibility_phrases: list[str] = Field(default_factory=list)
    locations: list[str] = Field(default_factory=list)
    organizations: list[str] = Field(default_factory=list)
    deadlines: list[ParsedDeadline] = Field(default_factory=list)
    skills: list[str] = Field(default_factory=list)


class CandidateResult(BaseModel):
    is_candidate: bool
    is_followup_fragment: bool = False
    predicted_category: CategoryType = "OTHER"
    candidate_reasons: list[str] = Field(default_factory=list)
    signal_score: float = 0.0
    signals: NormalizedSignals


class BundleMessageView(BaseModel):
    model_config = ConfigDict(arbitrary_types_types=True)

    id: UUID
    source_id: UUID
    sender_name: str
    message_text: str
    normalized_text: str
    message_timestamp: datetime
    captured_at: datetime
    processing_status: str = "PENDING"
    candidate_reasons: list[str] = Field(default_factory=list)


class ContextBundle(BaseModel):
    user_id: UUID
    source_id: UUID
    primary_message_id: UUID
    supporting_message_ids: list[UUID] = Field(default_factory=list)
    messages: list[BundleMessageView] = Field(default_factory=list)
    evidence_links: list[str] = Field(default_factory=list)
    existing_knowledge_item_id: UUID | None = None
    content_hash: str = ""


class RedactedBundleMessage(BaseModel):
    message_id: str
    sender_alias: str
    timestamp_iso: str
    text: str


class ExtractedKnowledgeDraft(BaseModel):
    category: CategoryType = "OTHER"
    subcategory: str | None = None
    title: str
    summary: str
    organization: str | None = None
    location: str | None = None
    deadline_at: datetime | None = None
    url: str | None = None
    url_host_path: str | None = None
    category_attributes: dict[str, Any] = Field(default_factory=dict)
    unknown_fields: list[str] = Field(default_factory=list)
    supporting_message_ids: list[str] = Field(default_factory=list)
    extraction_version: str = "rules-v1"
    schema_version: str = SCHEMA_VERSION
    prompt_version: str = "none"
    llm_provider: str | None = None
    llm_model: str | None = None
    needs_llm_enrichment: bool = False


class ValidatedKnowledge(BaseModel):
    category: CategoryType
    subcategory: str | None = None
    title: str
    summary: str
    organization: str | None = None
    location: str | None = None
    deadline_at: datetime | None = None
    url: str | None = None
    url_host_path: str | None = None
    status: KnowledgeStatusType = "ACTIVE"
    validation_quality: ValidationQualityType = "PARTIAL"
    category_attributes: dict[str, Any] = Field(default_factory=dict)
    unknown_fields: list[str] = Field(default_factory=list)
    supporting_message_ids: list[str] = Field(default_factory=list)
    extraction_version: str
    schema_version: str
    prompt_version: str
    llm_provider: str | None = None
    llm_model: str | None = None
    canonical_hash: str
    grounding_rejections: list[str] = Field(default_factory=list)


# ---------------------------------------------------------------------------
# Strict Category Extraction Schemas v1 (for Structured Outputs & Validation)
# ---------------------------------------------------------------------------

class JobInternshipExtractionSchema(BaseModel):
    model_config = ConfigDict(extra="forbid")

    organization: str | None = None
    role: str | None = None
    employment_type: Literal["INTERNSHIP", "FULL_TIME", "PART_TIME", "REFERRAL", "UNKNOWN"] = "UNKNOWN"
    eligibility: str | None = None
    skills: list[str] = Field(default_factory=list)
    compensation: str | None = None
    location: str | None = None
    application_url: str | None = None
    deadline_iso: str | None = None
    summary: str
    unknown_fields: list[str] = Field(default_factory=list)
    supporting_message_ids: list[str] = Field(default_factory=list)


class HackathonEventExtractionSchema(BaseModel):
    model_config = ConfigDict(extra="forbid")

    event_name: str | None = None
    organizer: str | None = None
    event_type: Literal["HACKATHON", "COMPETITION", "WORKSHOP", "CONFERENCE", "SCHOLARSHIP", "UNKNOWN"] = "UNKNOWN"
    start_date_iso: str | None = None
    end_date_iso: str | None = None
    registration_deadline_iso: str | None = None
    location_or_mode: str | None = None
    registration_url: str | None = None
    eligibility: str | None = None
    summary: str
    unknown_fields: list[str] = Field(default_factory=list)
    supporting_message_ids: list[str] = Field(default_factory=list)


class LearningResourceExtractionSchema(BaseModel):
    model_config = ConfigDict(extra="forbid")

    title: str | None = None
    provider: str | None = None
    resource_type: Literal["COURSE", "TUTORIAL", "DOCS", "REPO", "VIDEO", "BOOK", "UNKNOWN"] = "UNKNOWN"
    topic: str | None = None
    difficulty: Literal["BEGINNER", "INTERMEDIATE", "ADVANCED", "UNKNOWN"] = "UNKNOWN"
    url: str | None = None
    cost: str | None = None
    summary: str
    unknown_fields: list[str] = Field(default_factory=list)
    supporting_message_ids: list[str] = Field(default_factory=list)


class TechKnowledgeExtractionSchema(BaseModel):
    model_config = ConfigDict(extra="forbid")

    topic: str | None = None
    problem: str | None = None
    explanation: str | None = None
    solution: str | None = None
    links: list[str] = Field(default_factory=list)
    summary: str
    unknown_fields: list[str] = Field(default_factory=list)
    supporting_message_ids: list[str] = Field(default_factory=list)


CATEGORY_SCHEMA_MAP: dict[CategoryType, type[BaseModel]] = {
    "JOB_INTERNSHIP": JobInternshipExtractionSchema,
    "REFERRAL_PLACEMENT": JobInternshipExtractionSchema,
    "HACKATHON_EVENT": HackathonEventExtractionSchema,
    "SCHOLARSHIP_PROGRAM": HackathonEventExtractionSchema,
    "LEARNING_RESOURCE": LearningResourceExtractionSchema,
    "TECH_KNOWLEDGE": TechKnowledgeExtractionSchema,
    "OTHER": JobInternshipExtractionSchema,
}


def _close_object_schemas(node: Any) -> Any:
    """Recursively ensure every JSON Schema object node sets additionalProperties: false and lists all properties in required."""
    if isinstance(node, dict):
        out = {k: _close_object_schemas(v) for k, v in node.items()}
        if out.get("type") == "object":
            if "additionalProperties" not in out:
                out["additionalProperties"] = False
            props = out.get("properties")
            if isinstance(props, dict):
                out["required"] = list(props.keys())
        return out
    if isinstance(node, list):
        return [_close_object_schemas(v) for v in node]
    return node


def get_json_schema_for_category(category: CategoryType) -> dict[str, Any]:
    model_cls = CATEGORY_SCHEMA_MAP.get(category, JobInternshipExtractionSchema)
    return _close_object_schemas(model_cls.model_json_schema())
