from datetime import datetime
from typing import Any, Literal
from uuid import UUID

from pydantic import BaseModel, Field, field_validator


class BatchMessageItem(BaseModel):
    client_message_id: UUID
    client_source_id: UUID
    sender_name: str = Field(min_length=1, max_length=256)
    message_text: str = Field(min_length=1, max_length=16_384)
    normalized_text: str = Field(default="", max_length=16_384)
    source_type: Literal["NOTIFICATION", "CHAT_EXPORT", "SHARED"]
    source_package: str | None = Field(default=None, max_length=128)
    is_low_importance_channel: bool = False
    message_timestamp: datetime
    captured_at: datetime
    client_fingerprint: str = Field(min_length=64, max_length=64)

    @field_validator("client_fingerprint")
    @classmethod
    def validate_sha256_hex(cls, v: str) -> str:
        lowered = v.lower()
        if any(c not in "0123456789abcdef" for c in lowered):
            raise ValueError("client_fingerprint must be a 64-character hex SHA-256 digest.")
        return lowered


class BatchUploadRequest(BaseModel):
    batch_id: UUID
    items: list[dict[str, Any]] = Field(min_length=1, max_length=100)


class BatchItemResult(BaseModel):
    client_message_id: UUID | None
    status: Literal[
        "CREATED",
        "DUPLICATE",
        "RETRYABLE_ERROR",
        "REJECTED_SOURCE_DELETED",
        "REJECTED_UNAUTHORIZED_SOURCE",
        "VALIDATION_ERROR",
    ]
    remote_id: UUID | None = None
    error_code: str | None = None


class BatchUploadResponse(BaseModel):
    batch_id: UUID
    server_time: datetime
    results: list[BatchItemResult]


class MessageDeletionRequest(BaseModel):
    message_ids: list[UUID] = Field(default_factory=list, max_length=500)
    source_wipes: list[UUID] = Field(default_factory=list, max_length=100)
    wipe_all_before: datetime | None = None


class MessageDeletionItemResult(BaseModel):
    client_message_id: UUID
    status: Literal["DELETED", "NOT_FOUND"]


class MessageDeletionResponse(BaseModel):
    results: list[MessageDeletionItemResult]
    deleted_count: int
    provenance_recompute_queued: bool


class CollectionEventItem(BaseModel):
    client_source_id: UUID | None = None
    event_type: str = Field(min_length=1, max_length=64)
    details_code: str = Field(min_length=1, max_length=256)
    metadata: dict[str, Any] = Field(default_factory=dict)
    occurred_at: datetime


class CollectionEventBatchRequest(BaseModel):
    events: list[CollectionEventItem] = Field(min_length=1, max_length=100)


class CollectionEventBatchResponse(BaseModel):
    recorded: int


class MessageItemResponse(BaseModel):
    remote_id: UUID
    client_message_id: UUID
    source_id: UUID
    sender_name: str
    message_text: str
    normalized_text: str
    source_type: str
    is_low_importance_channel: bool
    message_timestamp: datetime
    captured_at: datetime
    processing_status: str


class MessageListResponse(BaseModel):
    items: list[MessageItemResponse]
    next_cursor: str | None = None

