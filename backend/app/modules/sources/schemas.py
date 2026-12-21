from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, Field


class SourceSyncItem(BaseModel):
    client_source_id: UUID
    platform: Literal["WHATSAPP", "WHATSAPP_BUSINESS", "IMPORT"] = "WHATSAPP"
    display_name: str = Field(min_length=1, max_length=256)
    is_monitored: bool = True
    notification_capture_allowed: bool = True
    import_allowed: bool = True
    llm_processing_allowed: bool = False
    consent_version: str = Field(default="v1", max_length=32)
    deleted_at: datetime | None = None
    updated_at: datetime | None = None


class SourceSyncRequest(BaseModel):
    sources: list[SourceSyncItem] = Field(max_length=100)


class SourceResponse(BaseModel):
    remote_id: UUID
    client_source_id: UUID
    platform: str
    display_name: str
    normalized_name: str
    is_monitored: bool
    notification_capture_allowed: bool
    import_allowed: bool
    llm_processing_allowed: bool
    deleted_at: datetime | None
    updated_at: datetime


class SourceSyncResponse(BaseModel):
    sources: list[SourceResponse]


class SourceDeleteResponse(BaseModel):
    client_source_id: UUID
    status: str
    deleted_messages: int
    provenance_recompute_queued: bool
