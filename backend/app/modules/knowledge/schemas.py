from datetime import datetime
from typing import Any, Literal
from uuid import UUID

from pydantic import BaseModel, Field

FeedbackType = Literal["USEFUL", "IRRELEVANT", "INCORRECT_FIELD", "DUPLICATE", "EXPIRED"]


class KnowledgeSummaryResponse(BaseModel):
    id: UUID
    category: str
    subcategory: str | None = None
    title: str
    summary: str
    organization: str | None = None
    location: str | None = None
    deadline_at: datetime | None = None
    url: str | None = None
    status: str
    validation_quality: str
    category_attributes: dict[str, Any] = Field(default_factory=dict)
    unknown_fields: list[str] = Field(default_factory=list)
    extraction_version: str
    source_count: int = 0
    source_names: list[str] = Field(default_factory=list)
    is_saved: bool = False
    saved_notes: str | None = None
    reminder_at: datetime | None = None
    created_at: datetime
    updated_at: datetime


class ProvenanceReferenceResponse(BaseModel):
    message_id: UUID
    source_id: UUID
    source_name: str
    sender_name: str
    message_text: str
    source_type: str
    contribution_type: str
    message_timestamp: datetime


class FeedbackEntryResponse(BaseModel):
    id: UUID
    feedback_type: str
    details: dict[str, Any] = Field(default_factory=dict)
    created_at: datetime


class KnowledgeDetailResponse(KnowledgeSummaryResponse):
    llm_provider: str | None = None
    llm_model: str | None = None
    schema_version: str
    prompt_version: str
    update_history: list[dict[str, Any]] = Field(default_factory=list)
    sources: list[ProvenanceReferenceResponse] = Field(default_factory=list)
    user_feedback: list[FeedbackEntryResponse] = Field(default_factory=list)


class KnowledgeFeedResponse(BaseModel):
    items: list[KnowledgeSummaryResponse]
    next_cursor: str | None = None


class MatchingMessageSnippetResponse(BaseModel):
    message_id: UUID
    source_id: UUID
    source_name: str
    sender_name: str
    message_text: str
    message_timestamp: datetime


class KnowledgeSearchResponse(BaseModel):
    items: list[KnowledgeSummaryResponse]
    matching_messages: list[MatchingMessageSnippetResponse] = Field(default_factory=list)
    next_cursor: str | None = None


class SaveItemRequest(BaseModel):
    notes: str | None = Field(default=None, max_length=2000)
    reminder_at: datetime | None = None


class SavedItemResponse(BaseModel):
    knowledge_item_id: UUID
    notes: str | None = None
    reminder_at: datetime | None = None
    saved_at: datetime
    item: KnowledgeSummaryResponse


class SavedListResponse(BaseModel):
    items: list[SavedItemResponse]
    next_cursor: str | None = None


class FeedbackRequest(BaseModel):
    feedback_type: FeedbackType
    details: dict[str, Any] = Field(default_factory=dict)
