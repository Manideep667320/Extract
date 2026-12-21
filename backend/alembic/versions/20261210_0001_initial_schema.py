"""Initial Extract schema, indexes, RLS policies, and outbox dispatcher function.

Revision ID: 20261210_0001
Revises: None
Create Date: 2026-12-10
"""

from collections.abc import Sequence

from alembic import op

revision: str = "20261210_0001"
down_revision: str | None = None
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

TENANT_TABLES = (
    "user_devices",
    "sources",
    "source_permissions",
    "import_jobs",
    "messages",
    "message_fingerprints",
    "collection_events",
    "outbox_events",
    "knowledge_items",
    "knowledge_sources",
    "knowledge_embeddings",
    "saved_items",
    "user_feedback",
    "notifications",
)


def upgrade() -> None:
    op.execute("CREATE EXTENSION IF NOT EXISTS pgcrypto;")
    op.execute("CREATE EXTENSION IF NOT EXISTS vector;")

    op.execute(
        """
        CREATE TABLE users (
            id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            firebase_uid            TEXT NOT NULL UNIQUE,
            email                   TEXT,
            display_name            TEXT,
            status                  TEXT NOT NULL DEFAULT 'ACTIVE'
                                    CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DELETING')),
            daily_llm_token_budget  INT NOT NULL DEFAULT 50000,
            created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
        );

        CREATE TABLE user_devices (
            id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            client_device_id    UUID NOT NULL,
            device_name         TEXT,
            os_version          TEXT,
            app_version         TEXT,
            fcm_token           TEXT,
            is_revoked          BOOLEAN NOT NULL DEFAULT FALSE,
            last_seen_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            UNIQUE (user_id, client_device_id)
        );

        CREATE TABLE sources (
            id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            client_source_id    UUID NOT NULL,
            platform            TEXT NOT NULL DEFAULT 'WHATSAPP'
                                CHECK (platform IN ('WHATSAPP', 'WHATSAPP_BUSINESS', 'IMPORT')),
            display_name        TEXT NOT NULL,
            normalized_name     TEXT NOT NULL,
            is_monitored        BOOLEAN NOT NULL DEFAULT TRUE,
            deleted_at          TIMESTAMPTZ,
            created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            UNIQUE (id, user_id),
            UNIQUE (user_id, client_source_id)
        );

        CREATE TABLE source_permissions (
            id                              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id                         UUID NOT NULL,
            source_id                       UUID NOT NULL,
            notification_capture_allowed    BOOLEAN NOT NULL DEFAULT TRUE,
            import_allowed                  BOOLEAN NOT NULL DEFAULT TRUE,
            llm_processing_allowed          BOOLEAN NOT NULL DEFAULT FALSE,
            consent_version                 TEXT NOT NULL DEFAULT 'v1',
            granted_at                      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            revoked_at                      TIMESTAMPTZ,
            FOREIGN KEY (source_id, user_id) REFERENCES sources(id, user_id) ON DELETE CASCADE,
            UNIQUE (user_id, source_id)
        );

        CREATE TABLE import_jobs (
            id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id             UUID NOT NULL,
            source_id           UUID NOT NULL,
            device_id           UUID REFERENCES user_devices(id) ON DELETE SET NULL,
            import_type         TEXT NOT NULL CHECK (import_type IN ('CHAT_EXPORT_TXT', 'CHAT_EXPORT_ZIP', 'SHARED_TEXT')),
            object_storage_key  TEXT,
            total_parsed        INT NOT NULL DEFAULT 0,
            inserted_count      INT NOT NULL DEFAULT 0,
            duplicate_count     INT NOT NULL DEFAULT 0,
            status              TEXT NOT NULL DEFAULT 'PENDING'
                                CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED')),
            error_summary       TEXT,
            created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            completed_at        TIMESTAMPTZ,
            FOREIGN KEY (source_id, user_id) REFERENCES sources(id, user_id) ON DELETE CASCADE
        );

        CREATE TABLE messages (
            id                          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id                     UUID NOT NULL,
            source_id                   UUID NOT NULL,
            device_id                   UUID REFERENCES user_devices(id) ON DELETE SET NULL,
            import_job_id               UUID REFERENCES import_jobs(id) ON DELETE SET NULL,
            client_message_id           UUID NOT NULL,
            sender_name                 TEXT NOT NULL,
            message_text                TEXT NOT NULL CHECK (char_length(message_text) <= 16384),
            normalized_text             TEXT NOT NULL,
            source_type                 TEXT NOT NULL CHECK (source_type IN ('NOTIFICATION', 'CHAT_EXPORT', 'SHARED')),
            source_package              TEXT,
            is_low_importance_channel   BOOLEAN NOT NULL DEFAULT FALSE,
            message_timestamp           TIMESTAMPTZ NOT NULL,
            captured_at                 TIMESTAMPTZ NOT NULL,
            client_fingerprint          CHAR(64) NOT NULL,
            minute_bucket_hash          CHAR(64) NOT NULL,
            processing_status           TEXT NOT NULL DEFAULT 'PENDING'
                                        CHECK (processing_status IN ('PENDING', 'STORED_NON_CANDIDATE', 'CANDIDATE_QUEUED', 'PROCESSED', 'FAILED')),
            candidate_reasons           JSONB NOT NULL DEFAULT '[]'::jsonb,
            metadata                    JSONB NOT NULL DEFAULT '{}'::jsonb,
            search_tsv                  TSVECTOR GENERATED ALWAYS AS (
                                            to_tsvector('english', COALESCE(normalized_text, ''))
                                        ) STORED,
            deleted_at                  TIMESTAMPTZ,
            created_at                  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            FOREIGN KEY (source_id, user_id) REFERENCES sources(id, user_id) ON DELETE CASCADE,
            UNIQUE (id, user_id),
            UNIQUE (user_id, client_message_id)
        );

        CREATE TABLE message_fingerprints (
            id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id             UUID NOT NULL,
            source_id           UUID NOT NULL,
            message_id          UUID NOT NULL,
            fingerprint_type    TEXT NOT NULL CHECK (fingerprint_type IN ('EXACT_CLIENT', 'MINUTE_BUCKET')),
            fingerprint_hash    CHAR(64) NOT NULL,
            source_type         TEXT NOT NULL CHECK (source_type IN ('NOTIFICATION', 'CHAT_EXPORT', 'SHARED')),
            created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            FOREIGN KEY (message_id, user_id) REFERENCES messages(id, user_id) ON DELETE CASCADE,
            FOREIGN KEY (source_id, user_id) REFERENCES sources(id, user_id) ON DELETE CASCADE
        );

        CREATE TABLE collection_events (
            id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            device_id       UUID REFERENCES user_devices(id) ON DELETE SET NULL,
            source_id       UUID REFERENCES sources(id) ON DELETE SET NULL,
            event_type      TEXT NOT NULL,
            details_code    TEXT NOT NULL,
            metadata        JSONB NOT NULL DEFAULT '{}'::jsonb,
            occurred_at     TIMESTAMPTZ NOT NULL,
            created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
        );

        CREATE TABLE outbox_events (
            id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            aggregate_type  TEXT NOT NULL,
            aggregate_id    UUID NOT NULL,
            event_type      TEXT NOT NULL,
            idempotency_key TEXT NOT NULL UNIQUE,
            payload         JSONB NOT NULL,
            status          TEXT NOT NULL DEFAULT 'PENDING'
                            CHECK (status IN ('PENDING', 'DISPATCHED', 'COMPLETED', 'FAILED', 'DEAD_LETTER')),
            attempts        INT NOT NULL DEFAULT 0,
            max_attempts    INT NOT NULL DEFAULT 5,
            available_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            locked_until    TIMESTAMPTZ,
            last_error      TEXT,
            created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
        );

        CREATE TABLE knowledge_items (
            id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            category            TEXT NOT NULL CHECK (category IN (
                                    'JOB_INTERNSHIP', 'REFERRAL_PLACEMENT', 'HACKATHON_EVENT',
                                    'SCHOLARSHIP_PROGRAM', 'LEARNING_RESOURCE', 'TECH_KNOWLEDGE', 'OTHER'
                                )),
            subcategory         TEXT,
            title               TEXT NOT NULL,
            summary             TEXT NOT NULL,
            organization        TEXT,
            location            TEXT,
            deadline_at         TIMESTAMPTZ,
            url                 TEXT,
            status              TEXT NOT NULL DEFAULT 'ACTIVE'
                                CHECK (status IN ('ACTIVE', 'EXPIRED', 'COMPLETED', 'CANCELLED', 'UNVERIFIED', 'UNKNOWN')),
            validation_quality  TEXT NOT NULL DEFAULT 'PARTIAL'
                                CHECK (validation_quality IN ('VERIFIED', 'PARTIAL', 'UNVERIFIED')),
            category_attributes JSONB NOT NULL DEFAULT '{}'::jsonb,
            unknown_fields      JSONB NOT NULL DEFAULT '[]'::jsonb,
            extraction_version  TEXT NOT NULL DEFAULT 'rules-v1',
            schema_version      TEXT NOT NULL DEFAULT 'v1',
            prompt_version      TEXT NOT NULL DEFAULT 'none',
            llm_provider        TEXT,
            llm_model           TEXT,
            canonical_hash      CHAR(64) NOT NULL,
            update_history      JSONB NOT NULL DEFAULT '[]'::jsonb,
            search_tsv          TSVECTOR GENERATED ALWAYS AS (
                                    to_tsvector('english', COALESCE(title, '') || ' ' || COALESCE(summary, '') || ' ' || COALESCE(organization, ''))
                                ) STORED,
            created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            UNIQUE (id, user_id)
        );

        CREATE TABLE knowledge_sources (
            knowledge_item_id   UUID NOT NULL,
            message_id          UUID NOT NULL,
            user_id             UUID NOT NULL,
            source_id           UUID NOT NULL,
            contribution_type   TEXT NOT NULL CHECK (contribution_type IN ('PRIMARY', 'CONTEXT_REPLY', 'UPDATE', 'DUPLICATE_MERGE')),
            created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            FOREIGN KEY (knowledge_item_id, user_id) REFERENCES knowledge_items(id, user_id) ON DELETE CASCADE,
            FOREIGN KEY (message_id, user_id) REFERENCES messages(id, user_id) ON DELETE CASCADE,
            FOREIGN KEY (source_id, user_id) REFERENCES sources(id, user_id) ON DELETE CASCADE,
            PRIMARY KEY (knowledge_item_id, message_id)
        );

        CREATE TABLE knowledge_embeddings (
            knowledge_item_id   UUID PRIMARY KEY,
            user_id             UUID NOT NULL,
            embedding_model     TEXT NOT NULL,
            embedding_dim       INT NOT NULL,
            embedding           VECTOR(768) NOT NULL,
            content_hash        CHAR(64) NOT NULL,
            updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            FOREIGN KEY (knowledge_item_id, user_id) REFERENCES knowledge_items(id, user_id) ON DELETE CASCADE
        );

        CREATE TABLE saved_items (
            user_id             UUID NOT NULL,
            knowledge_item_id   UUID NOT NULL,
            notes               TEXT,
            reminder_at         TIMESTAMPTZ,
            created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            FOREIGN KEY (knowledge_item_id, user_id) REFERENCES knowledge_items(id, user_id) ON DELETE CASCADE,
            PRIMARY KEY (user_id, knowledge_item_id)
        );

        CREATE TABLE user_feedback (
            id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            knowledge_item_id   UUID,
            message_id          UUID,
            feedback_type       TEXT NOT NULL CHECK (feedback_type IN ('USEFUL', 'IRRELEVANT', 'INCORRECT_FIELD', 'DUPLICATE', 'EXPIRED')),
            details             JSONB NOT NULL DEFAULT '{}'::jsonb,
            created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            FOREIGN KEY (knowledge_item_id, user_id) REFERENCES knowledge_items(id, user_id) ON DELETE CASCADE,
            FOREIGN KEY (message_id, user_id) REFERENCES messages(id, user_id) ON DELETE CASCADE
        );

        CREATE TABLE notifications (
            id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            knowledge_item_id   UUID,
            notification_type   TEXT NOT NULL CHECK (notification_type IN ('DEADLINE_REMINDER', 'NEW_OPPORTUNITY', 'SYNC_ALERT')),
            title               TEXT NOT NULL,
            body                TEXT NOT NULL,
            scheduled_for       TIMESTAMPTZ NOT NULL,
            sent_at             TIMESTAMPTZ,
            delivery_status     TEXT NOT NULL DEFAULT 'PENDING'
                                CHECK (delivery_status IN ('PENDING', 'SENT', 'FAILED', 'CANCELLED')),
            created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            FOREIGN KEY (knowledge_item_id, user_id) REFERENCES knowledge_items(id, user_id) ON DELETE CASCADE
        );

        CREATE TABLE audit_logs (
            id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_id         UUID,
            actor_type      TEXT NOT NULL CHECK (actor_type IN ('USER', 'SYSTEM', 'ADMIN')),
            action          TEXT NOT NULL,
            resource_type   TEXT NOT NULL,
            resource_id     TEXT,
            metadata        JSONB NOT NULL DEFAULT '{}'::jsonb,
            created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
        );
        """
    )

    # Indexes & partial unique constraints
    op.execute(
        """
        CREATE UNIQUE INDEX uq_sources_user_norm_active
            ON sources (user_id, normalized_name) WHERE deleted_at IS NULL;
        CREATE UNIQUE INDEX uq_msg_fp_exact
            ON message_fingerprints (user_id, source_id, fingerprint_hash)
            WHERE fingerprint_type = 'EXACT_CLIENT';
        CREATE INDEX idx_msg_fp_minute_bucket
            ON message_fingerprints (user_id, source_id, fingerprint_hash)
            WHERE fingerprint_type = 'MINUTE_BUCKET';

        CREATE INDEX idx_messages_user_captured
            ON messages (user_id, captured_at DESC) WHERE deleted_at IS NULL;
        CREATE INDEX idx_messages_user_source_captured
            ON messages (user_id, source_id, captured_at DESC) WHERE deleted_at IS NULL;
        CREATE INDEX idx_messages_search_tsv ON messages USING GIN (search_tsv);

        CREATE INDEX idx_outbox_pending
            ON outbox_events (available_at ASC) WHERE status = 'PENDING';
        CREATE INDEX idx_outbox_locked
            ON outbox_events (locked_until) WHERE status = 'DISPATCHED';

        CREATE INDEX idx_knowledge_user_cat_status
            ON knowledge_items (user_id, category, status, created_at DESC);
        CREATE INDEX idx_knowledge_user_deadline
            ON knowledge_items (user_id, deadline_at)
            WHERE deadline_at IS NOT NULL AND status = 'ACTIVE';
        CREATE INDEX idx_knowledge_canonical_hash
            ON knowledge_items (user_id, canonical_hash);
        CREATE INDEX idx_knowledge_search_tsv ON knowledge_items USING GIN (search_tsv);

        CREATE INDEX idx_knowledge_sources_msg ON knowledge_sources (message_id);
        CREATE INDEX idx_notifications_pending
            ON notifications (scheduled_for ASC) WHERE delivery_status = 'PENDING';
        """
    )

    # Fail-closed Row-Level Security on all tenant tables
    for table in TENANT_TABLES:
        op.execute(f"ALTER TABLE {table} ENABLE ROW LEVEL SECURITY;")
        op.execute(f"ALTER TABLE {table} FORCE ROW LEVEL SECURITY;")
        op.execute(
            f"""
            CREATE POLICY tenant_isolation_{table} ON {table}
                USING (user_id = NULLIF(current_setting('app.current_user_id', true), '')::uuid)
                WITH CHECK (user_id = NULLIF(current_setting('app.current_user_id', true), '')::uuid);
            """
        )

    # Narrow SECURITY DEFINER claim function for outbox dispatcher (bypasses per-user RLS solely to claim outbox rows)
    op.execute(
        """
        CREATE OR REPLACE FUNCTION claim_outbox_events(p_batch_size INT DEFAULT 100)
        RETURNS SETOF outbox_events
        LANGUAGE plpgsql
        SECURITY DEFINER
        SET search_path = public
        AS $$
        BEGIN
            RETURN QUERY
            UPDATE outbox_events
            SET status = 'DISPATCHED',
                locked_until = NOW() + INTERVAL '60 seconds',
                attempts = attempts + 1,
                updated_at = NOW()
            WHERE id IN (
                SELECT id FROM outbox_events
                WHERE (status = 'PENDING' AND available_at <= NOW())
                   OR (status = 'DISPATCHED' AND locked_until < NOW())
                ORDER BY created_at ASC
                LIMIT GREATEST(1, LEAST(p_batch_size, 500))
                FOR UPDATE SKIP LOCKED
            )
            RETURNING *;
        END;
        $$;
        """
    )


def downgrade() -> None:
    op.execute("DROP FUNCTION IF EXISTS claim_outbox_events(INT);")
    for table in reversed(TENANT_TABLES):
        op.execute(f"DROP POLICY IF EXISTS tenant_isolation_{table} ON {table};")
        op.execute(f"DROP TABLE IF EXISTS {table} CASCADE;")
    op.execute("DROP TABLE IF EXISTS audit_logs CASCADE;")
    op.execute("DROP TABLE IF EXISTS users CASCADE;")
