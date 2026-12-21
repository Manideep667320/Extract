from datetime import datetime
from uuid import UUID

from pydantic import BaseModel, Field


class UserProfileResponse(BaseModel):
    id: UUID
    email: str | None
    display_name: str | None
    status: str
    daily_llm_token_budget: int
    created_at: datetime


class RegisterDeviceRequest(BaseModel):
    client_device_id: UUID
    device_name: str | None = Field(default=None, max_length=128)
    os_version: str | None = Field(default=None, max_length=64)
    app_version: str | None = Field(default=None, max_length=64)
    fcm_token: str | None = Field(default=None, max_length=1024)


class DeviceResponse(BaseModel):
    id: UUID
    client_device_id: UUID
    device_name: str | None
    os_version: str | None
    app_version: str | None
    is_revoked: bool
    last_seen_at: datetime


class AccountDeletionResponse(BaseModel):
    status: str
    deleted_messages: int
    deleted_sources: int
    deleted_knowledge_items: int
