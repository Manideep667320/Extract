from datetime import UTC, datetime
from uuid import UUID, uuid4

import sqlalchemy as sa
from pgvector.sqlalchemy import Vector
from sqlalchemy import (
    Boolean,
    CheckConstraint,
    DateTime,
    ForeignKey,
    ForeignKeyConstraint,
    Index,
    Integer,
    String,
    Text,
    UniqueConstraint,
    Uuid,
)
from sqlalchemy.dialects import postgresql
from sqlalchemy.orm import Mapped, mapped_column

from app.db.base import Base

JSONVariant = sa.JSON().with_variant(postgresql.JSONB(), "postgresql")
VectorVariant = Vector(768).with_variant(sa.JSON(), "sqlite")


def utcnow() -> datetime:
    return datetime.now(UTC)


class User(Base):
    __tablename__ = "users"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    firebase_uid: Mapped[str] = mapped_column(String(128), nullable=False, unique=True)
    email: Mapped[str | None] = mapped_column(String(320), nullable=True)
    display_name: Mapped[str | None] = mapped_column(String(200), nullable=True)
    status: Mapped[str] = mapped_column(String(20), nullable=False, default="ACTIVE")
    daily_llm_token_budget: Mapped[int] = mapped_column(Integer, nullable=False, default=50_000)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow, onupdate=utcnow)

    __table_args__ = (
        CheckConstraint("status IN ('ACTIVE', 'SUSPENDED', 'DELETING')", name="ck_users_status"),
    )


class UserDevice(Base):
    __tablename__ = "user_devices"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), nullable=False)
    client_device_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    device_name: Mapped[str | None] = mapped_column(String(128), nullable=True)
    os_version: Mapped[str | None] = mapped_column(String(64), nullable=True)
    app_version: Mapped[str | None] = mapped_column(String(64), nullable=True)
    fcm_token: Mapped[str | None] = mapped_column(Text, nullable=True)
    is_revoked: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    last_seen_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)

    __table_args__ = (
        UniqueConstraint("user_id", "client_device_id", name="uq_user_devices_client"),
    )


class Source(Base):
    __tablename__ = "sources"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), nullable=False)
    client_source_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    platform: Mapped[str] = mapped_column(String(32), nullable=False, default="WHATSAPP")
    display_name: Mapped[str] = mapped_column(String(256), nullable=False)
    normalized_name: Mapped[str] = mapped_column(String(256), nullable=False)
    is_monitored: Mapped[bool] = mapped_column(Boolean, nullable=False, default=True)
    deleted_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow, onupdate=utcnow)

    __table_args__ = (
        CheckConstraint("platform IN ('WHATSAPP', 'WHATSAPP_BUSINESS', 'IMPORT')", name="ck_sources_platform"),
        UniqueConstraint("id", "user_id", name="uq_sources_id_user"),
        UniqueConstraint("user_id", "client_source_id", name="uq_sources_user_client"),
        Index(
            "uq_sources_user_norm_active",
            "user_id",
            "normalized_name",
            unique=True,
            sqlite_where=sa.text("deleted_at IS NULL"),
            postgresql_where=sa.text("deleted_at IS NULL"),
        ),
    )


class SourcePermission(Base):
    __tablename__ = "source_permissions"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    source_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    notification_capture_allowed: Mapped[bool] = mapped_column(Boolean, nullable=False, default=True)
    import_allowed: Mapped[bool] = mapped_column(Boolean, nullable=False, default=True)
    llm_processing_allowed: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    consent_version: Mapped[str] = mapped_column(String(32), nullable=False, default="v1")
    granted_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)

    __table_args__ = (
        ForeignKeyConstraint(["source_id", "user_id"], ["sources.id", "sources.user_id"], ondelete="CASCADE"),
        UniqueConstraint("user_id", "source_id", name="uq_source_permissions_user_source"),
    )


class ImportJob(Base):
    __tablename__ = "import_jobs"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    source_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    device_id: Mapped[UUID | None] = mapped_column(Uuid(as_uuid=True), ForeignKey("user_devices.id", ondelete="SET NULL"), nullable=True)
    import_type: Mapped[str] = mapped_column(String(32), nullable=False)
    object_storage_key: Mapped[str | None] = mapped_column(Text, nullable=True)
    total_parsed: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    inserted_count: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    duplicate_count: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    status: Mapped[str] = mapped_column(String(24), nullable=False, default="PENDING")
    error_summary: Mapped[str | None] = mapped_column(Text, nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)
    completed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)

    __table_args__ = (
        CheckConstraint("import_type IN ('CHAT_EXPORT_TXT', 'CHAT_EXPORT_ZIP', 'SHARED_TEXT')", name="ck_import_jobs_type"),
        CheckConstraint("status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED')", name="ck_import_jobs_status"),
        ForeignKeyConstraint(["source_id", "user_id"], ["sources.id", "sources.user_id"], ondelete="CASCADE"),
    )


class Message(Base):
    __tablename__ = "messages"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    source_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    device_id: Mapped[UUID | None] = mapped_column(Uuid(as_uuid=True), ForeignKey("user_devices.id", ondelete="SET NULL"), nullable=True)
    import_job_id: Mapped[UUID | None] = mapped_column(Uuid(as_uuid=True), ForeignKey("import_jobs.id", ondelete="SET NULL"), nullable=True)
    client_message_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    sender_name: Mapped[str] = mapped_column(String(256), nullable=False)
    message_text: Mapped[str] = mapped_column(Text, nullable=False)
    normalized_text: Mapped[str] = mapped_column(Text, nullable=False)
    source_type: Mapped[str] = mapped_column(String(24), nullable=False)
    source_package: Mapped[str | None] = mapped_column(String(128), nullable=True)
    is_low_importance_channel: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    message_timestamp: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    captured_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    client_fingerprint: Mapped[str] = mapped_column(String(64), nullable=False)
    minute_bucket_hash: Mapped[str] = mapped_column(String(64), nullable=False)
    processing_status: Mapped[str] = mapped_column(String(32), nullable=False, default="PENDING")
    candidate_reasons: Mapped[list] = mapped_column(JSONVariant, nullable=False, default=list)
    metadata_json: Mapped[dict] = mapped_column("metadata", JSONVariant, nullable=False, default=dict)
    deleted_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)

    __table_args__ = (
        CheckConstraint("length(message_text) <= 16384", name="ck_messages_max_length"),
        CheckConstraint("source_type IN ('NOTIFICATION', 'CHAT_EXPORT', 'SHARED')", name="ck_messages_source_type"),
        CheckConstraint(
            "processing_status IN ('PENDING', 'STORED_NON_CANDIDATE', 'CANDIDATE_QUEUED', 'PROCESSED', 'FAILED')",
            name="ck_messages_proc_status",
        ),
        ForeignKeyConstraint(["source_id", "user_id"], ["sources.id", "sources.user_id"], ondelete="CASCADE"),
        UniqueConstraint("id", "user_id", name="uq_messages_id_user"),
        UniqueConstraint("user_id", "client_message_id", name="uq_messages_user_client_id"),
        Index(
            "idx_messages_user_captured",
            "user_id",
            "captured_at",
            postgresql_where=sa.text("deleted_at IS NULL"),
        ),
        Index(
            "idx_messages_user_source_captured",
            "user_id",
            "source_id",
            "captured_at",
            postgresql_where=sa.text("deleted_at IS NULL"),
        ),
    )


class MessageFingerprint(Base):
    __tablename__ = "message_fingerprints"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    source_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    message_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    fingerprint_type: Mapped[str] = mapped_column(String(24), nullable=False)
    fingerprint_hash: Mapped[str] = mapped_column(String(64), nullable=False)
    source_type: Mapped[str] = mapped_column(String(24), nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)

    __table_args__ = (
        CheckConstraint("fingerprint_type IN ('EXACT_CLIENT', 'MINUTE_BUCKET')", name="ck_msg_fp_type"),
        CheckConstraint("source_type IN ('NOTIFICATION', 'CHAT_EXPORT', 'SHARED')", name="ck_msg_fp_source_type"),
        ForeignKeyConstraint(["message_id", "user_id"], ["messages.id", "messages.user_id"], ondelete="CASCADE"),
        ForeignKeyConstraint(["source_id", "user_id"], ["sources.id", "sources.user_id"], ondelete="CASCADE"),
        Index(
            "uq_msg_fp_exact",
            "user_id",
            "source_id",
            "fingerprint_hash",
            unique=True,
            sqlite_where=sa.text("fingerprint_type = 'EXACT_CLIENT'"),
            postgresql_where=sa.text("fingerprint_type = 'EXACT_CLIENT'"),
        ),
        Index(
            "idx_msg_fp_minute_bucket",
            "user_id",
            "source_id",
            "fingerprint_hash",
            sqlite_where=sa.text("fingerprint_type = 'MINUTE_BUCKET'"),
            postgresql_where=sa.text("fingerprint_type = 'MINUTE_BUCKET'"),
        ),
    )


class CollectionEvent(Base):
    __tablename__ = "collection_events"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), nullable=False)
    device_id: Mapped[UUID | None] = mapped_column(Uuid(as_uuid=True), ForeignKey("user_devices.id", ondelete="SET NULL"), nullable=True)
    source_id: Mapped[UUID | None] = mapped_column(Uuid(as_uuid=True), ForeignKey("sources.id", ondelete="SET NULL"), nullable=True)
    event_type: Mapped[str] = mapped_column(String(64), nullable=False)
    details_code: Mapped[str] = mapped_column(String(256), nullable=False)
    metadata_json: Mapped[dict] = mapped_column("metadata", JSONVariant, nullable=False, default=dict)
    occurred_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)


class OutboxEvent(Base):
    __tablename__ = "outbox_events"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), nullable=False)
    aggregate_type: Mapped[str] = mapped_column(String(64), nullable=False)
    aggregate_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    event_type: Mapped[str] = mapped_column(String(64), nullable=False)
    idempotency_key: Mapped[str] = mapped_column(String(256), nullable=False, unique=True)
    payload: Mapped[dict] = mapped_column(JSONVariant, nullable=False)
    status: Mapped[str] = mapped_column(String(24), nullable=False, default="PENDING")
    attempts: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    max_attempts: Mapped[int] = mapped_column(Integer, nullable=False, default=5)
    available_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)
    locked_until: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    last_error: Mapped[str | None] = mapped_column(Text, nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow, onupdate=utcnow)

    __table_args__ = (
        CheckConstraint(
            "status IN ('PENDING', 'DISPATCHED', 'COMPLETED', 'FAILED', 'DEAD_LETTER')",
            name="ck_outbox_status",
        ),
        Index("idx_outbox_pending", "available_at", postgresql_where=sa.text("status = 'PENDING'")),
        Index("idx_outbox_locked", "locked_until", postgresql_where=sa.text("status = 'DISPATCHED'")),
    )


class KnowledgeItem(Base):
    __tablename__ = "knowledge_items"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), nullable=False)
    category: Mapped[str] = mapped_column(String(32), nullable=False)
    subcategory: Mapped[str | None] = mapped_column(String(64), nullable=True)
    title: Mapped[str] = mapped_column(String(512), nullable=False)
    summary: Mapped[str] = mapped_column(Text, nullable=False)
    organization: Mapped[str | None] = mapped_column(String(256), nullable=True)
    location: Mapped[str | None] = mapped_column(String(256), nullable=True)
    deadline_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    url: Mapped[str | None] = mapped_column(Text, nullable=True)
    status: Mapped[str] = mapped_column(String(24), nullable=False, default="ACTIVE")
    validation_quality: Mapped[str] = mapped_column(String(24), nullable=False, default="PARTIAL")
    category_attributes: Mapped[dict] = mapped_column(JSONVariant, nullable=False, default=dict)
    unknown_fields: Mapped[list] = mapped_column(JSONVariant, nullable=False, default=list)
    extraction_version: Mapped[str] = mapped_column(String(32), nullable=False, default="rules-v1")
    schema_version: Mapped[str] = mapped_column(String(32), nullable=False, default="v1")
    prompt_version: Mapped[str] = mapped_column(String(32), nullable=False, default="none")
    llm_provider: Mapped[str | None] = mapped_column(String(64), nullable=True)
    llm_model: Mapped[str | None] = mapped_column(String(128), nullable=True)
    canonical_hash: Mapped[str] = mapped_column(String(64), nullable=False)
    update_history: Mapped[list] = mapped_column(JSONVariant, nullable=False, default=list)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow, onupdate=utcnow)

    __table_args__ = (
        CheckConstraint(
            "category IN ('JOB_INTERNSHIP', 'REFERRAL_PLACEMENT', 'HACKATHON_EVENT', 'SCHOLARSHIP_PROGRAM', 'LEARNING_RESOURCE', 'TECH_KNOWLEDGE', 'OTHER')",
            name="ck_knowledge_category",
        ),
        CheckConstraint(
            "status IN ('ACTIVE', 'EXPIRED', 'COMPLETED', 'CANCELLED', 'UNVERIFIED', 'UNKNOWN')",
            name="ck_knowledge_status",
        ),
        CheckConstraint(
            "validation_quality IN ('VERIFIED', 'PARTIAL', 'UNVERIFIED')",
            name="ck_knowledge_quality",
        ),
        UniqueConstraint("id", "user_id", name="uq_knowledge_id_user"),
        Index("idx_knowledge_user_cat_status", "user_id", "category", "status", "created_at"),
        Index("idx_knowledge_canonical_hash", "user_id", "canonical_hash"),
    )


class KnowledgeSource(Base):
    __tablename__ = "knowledge_sources"

    knowledge_item_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True)
    message_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    source_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    contribution_type: Mapped[str] = mapped_column(String(32), nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)

    __table_args__ = (
        CheckConstraint(
            "contribution_type IN ('PRIMARY', 'CONTEXT_REPLY', 'UPDATE', 'DUPLICATE_MERGE')",
            name="ck_knowledge_sources_type",
        ),
        ForeignKeyConstraint(["knowledge_item_id", "user_id"], ["knowledge_items.id", "knowledge_items.user_id"], ondelete="CASCADE"),
        ForeignKeyConstraint(["message_id", "user_id"], ["messages.id", "messages.user_id"], ondelete="CASCADE"),
        ForeignKeyConstraint(["source_id", "user_id"], ["sources.id", "sources.user_id"], ondelete="CASCADE"),
        Index("idx_knowledge_sources_msg", "message_id"),
    )


class KnowledgeEmbedding(Base):
    __tablename__ = "knowledge_embeddings"

    knowledge_item_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    embedding_model: Mapped[str] = mapped_column(String(128), nullable=False)
    embedding_dim: Mapped[int] = mapped_column(Integer, nullable=False)
    embedding: Mapped[list[float]] = mapped_column(VectorVariant, nullable=False)
    content_hash: Mapped[str] = mapped_column(String(64), nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow, onupdate=utcnow)

    __table_args__ = (
        ForeignKeyConstraint(["knowledge_item_id", "user_id"], ["knowledge_items.id", "knowledge_items.user_id"], ondelete="CASCADE"),
    )


class SavedItem(Base):
    __tablename__ = "saved_items"

    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True)
    knowledge_item_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True)
    notes: Mapped[str | None] = mapped_column(Text, nullable=True)
    reminder_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)

    __table_args__ = (
        ForeignKeyConstraint(["knowledge_item_id", "user_id"], ["knowledge_items.id", "knowledge_items.user_id"], ondelete="CASCADE"),
    )


class UserFeedback(Base):
    __tablename__ = "user_feedback"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), nullable=False)
    knowledge_item_id: Mapped[UUID | None] = mapped_column(Uuid(as_uuid=True), nullable=True)
    message_id: Mapped[UUID | None] = mapped_column(Uuid(as_uuid=True), nullable=True)
    feedback_type: Mapped[str] = mapped_column(String(32), nullable=False)
    details: Mapped[dict] = mapped_column(JSONVariant, nullable=False, default=dict)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)

    __table_args__ = (
        CheckConstraint(
            "feedback_type IN ('USEFUL', 'IRRELEVANT', 'INCORRECT_FIELD', 'DUPLICATE', 'EXPIRED')",
            name="ck_user_feedback_type",
        ),
        ForeignKeyConstraint(["knowledge_item_id", "user_id"], ["knowledge_items.id", "knowledge_items.user_id"], ondelete="CASCADE"),
        ForeignKeyConstraint(["message_id", "user_id"], ["messages.id", "messages.user_id"], ondelete="CASCADE"),
    )


class Notification(Base):
    __tablename__ = "notifications"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), nullable=False)
    knowledge_item_id: Mapped[UUID | None] = mapped_column(Uuid(as_uuid=True), nullable=True)
    notification_type: Mapped[str] = mapped_column(String(32), nullable=False)
    title: Mapped[str] = mapped_column(String(256), nullable=False)
    body: Mapped[str] = mapped_column(Text, nullable=False)
    scheduled_for: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    sent_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    delivery_status: Mapped[str] = mapped_column(String(24), nullable=False, default="PENDING")
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)

    __table_args__ = (
        CheckConstraint(
            "notification_type IN ('DEADLINE_REMINDER', 'NEW_OPPORTUNITY', 'SYNC_ALERT')",
            name="ck_notifications_type",
        ),
        CheckConstraint(
            "delivery_status IN ('PENDING', 'SENT', 'FAILED', 'CANCELLED')",
            name="ck_notifications_status",
        ),
        ForeignKeyConstraint(["knowledge_item_id", "user_id"], ["knowledge_items.id", "knowledge_items.user_id"], ondelete="CASCADE"),
        Index("idx_notifications_pending", "scheduled_for", postgresql_where=sa.text("delivery_status = 'PENDING'")),
    )


class AuditLog(Base):
    __tablename__ = "audit_logs"

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid4)
    user_id: Mapped[UUID | None] = mapped_column(Uuid(as_uuid=True), nullable=True)
    actor_type: Mapped[str] = mapped_column(String(24), nullable=False)
    action: Mapped[str] = mapped_column(String(64), nullable=False)
    resource_type: Mapped[str] = mapped_column(String(64), nullable=False)
    resource_id: Mapped[str | None] = mapped_column(String(128), nullable=True)
    metadata_json: Mapped[dict] = mapped_column("metadata", JSONVariant, nullable=False, default=dict)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, default=utcnow)

    __table_args__ = (
        CheckConstraint("actor_type IN ('USER', 'SYSTEM', 'ADMIN')", name="ck_audit_logs_actor"),
    )
