# Extract — Backend & Intelligence Technical Design Document (TDD)

**Status:** Reviewed Architecture Contract (Step 3 Architecture Review Complete — Ready for Step 4)  
**Target Stack:** FastAPI · PostgreSQL 16 (FTS + pgvector) · Redis · Celery · Firebase Auth · Android (Kotlin / Room / WorkManager / Retrofit / Hilt)  
**Repository Baseline Audited:** Room Schema v3 (`AppDatabase.kt`, `3.json`)

---

## 1. Product & Engineering Scope

**Extract** is an Android-first personal information intelligence platform that turns scattered messages from user-authorized WhatsApp groups and exports into structured, searchable, verifiable knowledge.

### 1.1 Product Wedge & Categories
* **Initial Market & Wedge (Release 1–2):** Students and early-career technology professionals tracking **Opportunity Intelligence** across:
  1. Jobs & Internships
  2. Referrals & Placements
  3. Hackathons & Competitions
  4. Scholarships & Programs
  5. Workshops & Technology Events
* **Long-Term Expansion (Release 3+):** Learning resources, technical knowledge/solutions, announcements, recommendations, and general reusable information.
* **Non-Goals:** Extract is not a WhatsApp replacement, generic job board, or raw message archive.

### 1.2 Audited Android P0 Baseline & Pre-Sync Gaps
Inspection of the current Android codebase (`app/src/main/java/com/extract/whatsappcollector/`) confirms:
* **Present & Verified:**
  * Multi-source ingestion (`WhatsAppNotificationListener`, `WhatsAppParser`, `WhatsAppChatExportParser`, `CorpusImporter`, `ACTION_SEND`/`ACTION_VIEW` intents in `MainActivity`).
  * Separate storage of `messageText` (raw) and `normalizedText` (`TextNormalizer`), atomic `LruCache` + SHA-256 `fingerprint` (`CryptoUtils`), and SQLite `UNIQUE(fingerprint)`.
  * Room v3 (`exportSchema = true`, `MIGRATION_1_2`, `MIGRATION_2_3`, no destructive fallback) with sync-ready columns `syncStatus`, `remoteId`, `capturedAt`, `source`, `normalizedText`.
  * Privacy controls: pre-permission disclosure, `DiscoveryPreferences` toggle, source-scoped message deletion, `LOW_IMPORTANCE_CHANNEL` naming, 3-arg `onNotificationRemoved(..., reason)` tracking, and diagnostic logs free of raw message bodies or personal sender names.
* **Gaps to Resolve in Room v4 (Step 5 — Android Sync):**
  1. **No `client_message_id` UUID on `MessageEntity`:** Auto-increment SQLite `id` cannot serve as a globally unique idempotency key across reinstalls or multiple user devices.
  2. **Hard local deletes lose offline deletion intent:** `MessageDao.deleteById` and `deleteMessagesForGroup` currently hard-delete rows; an offline delete must record a local tombstone (`pending_deletions` or `deleted_at`) so the backend does not resurrect or retain deleted items.
  3. **No stable `source_id` UUID on `TargetGroupEntity`:** `target_groups` currently uses `groupName` as its primary key without `remote_id`, `sync_status`, or `deleted_at`.
  4. **Cross-source timestamp granularity skew:** Notifications record millisecond timestamps (`10:30:14.123`) while WhatsApp `.txt` exports record minute timestamps (`10:30:00.000`), producing different client SHA-256 fingerprints for the same message.

---

## 2. System Architecture

Extract uses a **modular monolith** with **asynchronous workers** and a **transactional outbox**.

```
┌──────────────────────────────────────────────────────────────────────────┐
│ Android App (Kotlin · Compose · Hilt · Room v4 · WorkManager · Retrofit) │
│  1. Captures notifications / exports / shares locally in Room (PENDING)  │
│  2. Authenticates via Google Sign-In -> Firebase Auth (ID Token)         │
│  3. WorkManager syncs batches & tombstones idempotently to FastAPI       │
└───────────────────────────────────┬──────────────────────────────────────┘
                                    │ HTTPS (TLS 1.3) + Bearer Firebase ID Token
                                    ▼
┌──────────────────────────────────────────────────────────────────────────┐
│ FastAPI Modular Monolith (Stateless API Containers behind Reverse Proxy) │
│  Modules: identity · sources · ingestion · knowledge · search · feedback │
│           notifications · audit                                          │
│                                                                          │
│  Single PostgreSQL Transaction:                                          │
│   1. Verify ownership / source authorization                             │
│   2. Upsert message + fingerprint (idempotent)                           │
│   3. Insert PENDING row into outbox_events                               │
└─────────┬───────────────────────────────────────────┬────────────────────┘
          │                                           │
          ▼                                           ▼
┌──────────────────────────────┐        ┌──────────────────────────────────┐
│ PostgreSQL 16 (Canonical DB) │        │ Outbox Dispatcher (Polling Loop) │
│  - RLS tenant isolation      │◄───────│  SELECT ... FOR UPDATE SKIP LOCKED│
│  - Raw corpus + Knowledge    │        │  Publishes tasks to Redis broker │
│  - FTS (GIN) + pgvector      │        └─────────────────┬────────────────┘
└─────────▲────────────────────┘                          │
          │                                               ▼
          │                              ┌─────────────────────────────────┐
          │                              │ Redis (Broker & Ephemeral Cache)│
          │                              └────────────────┬────────────────┘
          │                                               │
          │                                               ▼
          │                              ┌─────────────────────────────────┐
          └──────────────────────────────│ Celery Workers (Isolated Pools) │
                                         │  - detection & context grouping │
                                         │  - selective LLMProvider calls  │
                                         │  - validation & deduplication   │
                                         │  - embeddings (Release 3)       │
                                         └─────────────────────────────────┘
```

### 2.1 Explicit Non-Goals (Until Measured Load Requires Otherwise)
* **No microservices:** Keep strict Python module boundaries inside one FastAPI codebase.
* **No Kafka:** PostgreSQL Transactional Outbox + Redis/Celery handles initial throughput without broker operations overhead.
* **No Kubernetes on Day 1:** Deploy via Docker containers (API, Outbox Sweeper, Celery Workers, Redis) paired with **Neon** managed serverless PostgreSQL 16 (and optional local Postgres + Redis via Docker Compose for offline tests).
* **No standalone vector DB:** Use PostgreSQL `pgvector` when semantic search is introduced in Release 3.
* **No custom ML model training or multi-agent frameworks:** Use deterministic rules + structured LLM outputs behind a single adapter.

---

## 3. Authentication, Authorization & Tenant Isolation (RLS)

### 3.1 Identity Flow
1. User completes **Google Sign-In** on Android and signs into **Firebase Authentication**.
2. Android attaches `Authorization: Bearer <firebase_id_token>` and `X-Device-Id: <device_uuid>` on every API request.
3. FastAPI middleware/dependency verifies the token server-side via **Firebase Admin SDK**:
   * `auth.verify_id_token(token, check_revoked=True)`
4. Backend resolves the verified `firebase_uid` claim to an internal `users.id` (UUID) inside PostgreSQL (provisioning on first login).
5. **Hard Security Invariant:** `user_id` is **always** derived from the verified token claim—never accepted from query parameters, path overrides, or request bodies.

### 3.2 Two-Layer Security: App Authorization vs. PostgreSQL RLS
| Layer | Responsibility | Enforcement Mechanism |
| :--- | :--- | :--- |
| **Application Layer (FastAPI)** | Token verification, endpoint RBAC, device status check, input validation, ownership checks before mutations | FastAPI dependencies + explicit `WHERE user_id = :current_user_id` on queries |
| **Database Layer (PostgreSQL RLS)** | Defense-in-depth tenant boundary preventing cross-tenant leakage even if an application query omits a `WHERE` clause | `ENABLE ROW LEVEL SECURITY` + `FORCE ROW LEVEL SECURITY` on every tenant-owned table |

### 3.3 Safe RLS with Connection Pooling (`asyncpg` / `PgBouncer`)
Session-level `SET` leaks tenant state across pooled connections. Every database unit of work **must** bind tenant context scoped strictly to a transaction:
1. **Role Separation (Least Privilege — Critical on Neon):**
   * `extract_migrator` (or Neon DB owner `neondb_owner` during setup): Owns schema and runs Alembic migrations (`alembic upgrade head`) over Neon's **direct (unpooled)** URL.
   * `extract_app`: Dedicated non-superuser application role (`NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS`) used by FastAPI and per-user Celery task execution—never use Neon's `neondb_owner` at runtime, as table owners bypass non-forced RLS.
   * `extract_dispatcher`: Dedicated minimal role permitted **only** to execute `claim_outbox_events(INT)` (`SECURITY DEFINER`) on `outbox_events`; zero grants on `messages` or `knowledge_items`.
2. **Neon Pooled Connection Compatibility (`PgBouncer` Transaction Mode):**
   * Runtime services connect via Neon's `-pooler` endpoint (`ssl=require`) with `asyncpg` prepared statement caching disabled (`statement_cache_size=0`), while Alembic connects via `DIRECT_DATABASE_URL` (unpooled).
   * Because `PgBouncer` transaction pooling cannot safely hold session `SET` variables, tenant context is bound strictly per transaction:
   ```sql
   SELECT set_config('app.current_user_id', :user_id_str, true); -- true => is_local (transaction-scoped)
   ```
3. All tenant tables enforce:
   ```sql
   CREATE POLICY tenant_isolation ON <table_name>
       USING (user_id = NULLIF(current_setting('app.current_user_id', true), '')::uuid)
       WITH CHECK (user_id = NULLIF(current_setting('app.current_user_id', true), '')::uuid);
   ```
4. If `app.current_user_id` is unset or empty, `NULLIF(..., '')::uuid` evaluates to `NULL`, so `user_id = NULL` evaluates to `UNKNOWN`/`FALSE` and **zero rows are returned or writable** for `extract_app` (fail-closed).
5. **Cross-Tenant Integrity Guard:** In addition to RLS, parent tables (`sources`, `messages`, `knowledge_items`) declare `UNIQUE (id, user_id)` so child tables (`knowledge_sources`, `message_fingerprints`, `saved_items`, `knowledge_embeddings`, `user_feedback`) enforce **composite foreign keys** including `user_id`. Even a bug running under a privileged role cannot link Tenant A's `message_id` to Tenant B's `knowledge_item_id`.
6. **Device Revocation Enforcement:** Authenticated dependencies verify both `users.status == 'ACTIVE'` and that `X-Device-Id` exists in `user_devices` with `is_revoked == FALSE` (returning `403 DEVICE_REVOKED` otherwise; only `PUT /api/v1/devices/me` may register a new `client_device_id`).

### 3.4 Token Revocation, Devices & Account Deletion
* **Revocation:** `check_revoked=True` rejects tokens after password/security events or explicit logout/revocation (`auth.revoke_refresh_tokens(firebase_uid)`).
* **Device Management:** `user_devices` tracks active Android installations (`device_uuid`, `fcm_token`, `is_revoked`, `last_seen_at`). Revoking a device immediately rejects sync calls presenting that `X-Device-Id`.
* **Account Deletion (`DELETE /api/v1/account`):**
  1. Revokes Firebase tokens and marks `users.status = 'DELETING'`.
  2. Cascades deletion across `saved_items`, `user_feedback`, `notifications`, `knowledge_sources`, `knowledge_embeddings`, `knowledge_items`, `message_fingerprints`, `messages`, `import_jobs`, `collection_events`, `outbox_events`, `source_permissions`, `sources`, `user_devices`, and S3 import objects/Redis caches.
  3. Retains only a minimal compliance/security entry in `audit_logs` (hashed subject reference, timestamp, action `ACCOUNT_DELETED`, zero message text or PII) before deleting the `users` row.

---

## 4. PostgreSQL Database Design (Canonical Schema)

### 4.1 Design Principles
1. Raw `messages` and extracted `knowledge_items` are strictly separate.
2. `messages.message_text` is immutable; `normalized_text` is stored separately.
3. One `knowledge_item` links to 1..N supporting `messages` (across authorized groups) via `knowledge_sources`.
4. Category-specific attributes live in `JSONB` (`category_attributes`); unknown fields remain `null` or listed in `unknown_fields`.
5. Every tenant-owned table has `user_id UUID NOT NULL` with RLS enabled.

### 4.2 Core DDL Specification

```sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS vector; -- Used starting Release 3 for knowledge_embeddings

-- 1. Identity & Devices
CREATE TABLE users (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    firebase_uid    TEXT NOT NULL UNIQUE,
    email           TEXT,
    display_name    TEXT,
    status          TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DELETING')),
    daily_llm_token_budget INT NOT NULL DEFAULT 50000,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE user_devices (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    client_device_id UUID NOT NULL,
    device_name     TEXT,
    os_version      TEXT,
    app_version     TEXT,
    fcm_token       TEXT,
    is_revoked      BOOLEAN NOT NULL DEFAULT FALSE,
    last_seen_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, client_device_id)
);

-- 2. Sources & Permissions
CREATE TABLE sources (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    client_source_id    UUID NOT NULL,
    platform            TEXT NOT NULL DEFAULT 'WHATSAPP' CHECK (platform IN ('WHATSAPP', 'WHATSAPP_BUSINESS', 'IMPORT')),
    display_name        TEXT NOT NULL,
    normalized_name     TEXT NOT NULL,
    is_monitored        BOOLEAN NOT NULL DEFAULT TRUE,
    deleted_at          TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (id, user_id),
    UNIQUE (user_id, client_source_id)
);
-- Note: Active normalized_name uniqueness is enforced via partial index (WHERE deleted_at IS NULL)
-- so deleting a source allows cleanly reconnecting the same group name later.

CREATE TABLE source_permissions (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL,
    source_id           UUID NOT NULL,
    notification_capture_allowed BOOLEAN NOT NULL DEFAULT TRUE,
    import_allowed      BOOLEAN NOT NULL DEFAULT TRUE,
    llm_processing_allowed BOOLEAN NOT NULL DEFAULT FALSE, -- Explicit opt-in consent before external LLM calls
    consent_version     TEXT NOT NULL,
    granted_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at          TIMESTAMPTZ,
    FOREIGN KEY (source_id, user_id) REFERENCES sources(id, user_id) ON DELETE CASCADE,
    UNIQUE (user_id, source_id)
);

-- 3. Ingestion & Raw Message Corpus
CREATE TABLE import_jobs (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL,
    source_id           UUID NOT NULL,
    device_id           UUID REFERENCES user_devices(id) ON DELETE SET NULL,
    import_type         TEXT NOT NULL CHECK (import_type IN ('CHAT_EXPORT_TXT', 'CHAT_EXPORT_ZIP', 'SHARED_TEXT')),
    object_storage_key  TEXT, -- Optional S3 key if permitted & retained
    total_parsed        INT NOT NULL DEFAULT 0,
    inserted_count      INT NOT NULL DEFAULT 0,
    duplicate_count     INT NOT NULL DEFAULT 0,
    status              TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED')),
    error_summary       TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at        TIMESTAMPTZ,
    FOREIGN KEY (source_id, user_id) REFERENCES sources(id, user_id) ON DELETE CASCADE
);

CREATE TABLE messages (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL,
    source_id           UUID NOT NULL,
    device_id           UUID REFERENCES user_devices(id) ON DELETE SET NULL,
    import_job_id       UUID REFERENCES import_jobs(id) ON DELETE SET NULL,
    client_message_id   UUID NOT NULL,
    sender_name         TEXT NOT NULL,
    message_text        TEXT NOT NULL CHECK (char_length(message_text) <= 16384), -- Immutable original text
    normalized_text     TEXT NOT NULL,        -- Derived text for rules/FTS
    source_type         TEXT NOT NULL CHECK (source_type IN ('NOTIFICATION', 'CHAT_EXPORT', 'SHARED')),
    source_package      TEXT,
    is_low_importance_channel BOOLEAN NOT NULL DEFAULT FALSE,
    message_timestamp   TIMESTAMPTZ NOT NULL,
    captured_at         TIMESTAMPTZ NOT NULL,
    client_fingerprint  CHAR(64) NOT NULL,
    minute_bucket_hash  CHAR(64) NOT NULL,    -- Secondary cross-source dedup key
    processing_status   TEXT NOT NULL DEFAULT 'PENDING'
                        CHECK (processing_status IN ('PENDING', 'STORED_NON_CANDIDATE', 'CANDIDATE_QUEUED', 'PROCESSED', 'FAILED')),
    candidate_reasons   JSONB NOT NULL DEFAULT '[]'::jsonb,
    metadata            JSONB NOT NULL DEFAULT '{}'::jsonb,
    search_tsv          TSVECTOR GENERATED ALWAYS AS (to_tsvector('english', COALESCE(normalized_text, ''))) STORED,
    deleted_at          TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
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
-- Note: EXACT_CLIENT uniqueness enforced via unique index; MINUTE_BUCKET is non-unique/indexed
-- so two identical short messages (e.g. "+1") in the same minute of the same source_type are not falsely dropped.

CREATE TABLE collection_events (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id           UUID REFERENCES user_devices(id) ON DELETE SET NULL,
    source_id           UUID REFERENCES sources(id) ON DELETE SET NULL,
    event_type          TEXT NOT NULL,
    details_code        TEXT NOT NULL,        -- Sanitized diagnostic code/summary; never raw message text
    metadata            JSONB NOT NULL DEFAULT '{}'::jsonb,
    occurred_at         TIMESTAMPTZ NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 4. Transactional Outbox
CREATE TABLE outbox_events (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    aggregate_type      TEXT NOT NULL,        -- e.g. 'message', 'source_deletion'
    aggregate_id        UUID NOT NULL,
    event_type          TEXT NOT NULL,        -- e.g. 'MESSAGE_INGESTED', 'RECOMPUTE_PROVENANCE'
    idempotency_key     TEXT NOT NULL UNIQUE,
    payload             JSONB NOT NULL,
    status              TEXT NOT NULL DEFAULT 'PENDING'
                        CHECK (status IN ('PENDING', 'DISPATCHED', 'COMPLETED', 'FAILED', 'DEAD_LETTER')),
    attempts            INT NOT NULL DEFAULT 0,
    max_attempts        INT NOT NULL DEFAULT 5,
    available_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    locked_until        TIMESTAMPTZ,
    last_error          TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 5. Intelligent Knowledge Corpus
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
    extraction_version  TEXT NOT NULL,
    schema_version      TEXT NOT NULL,
    prompt_version      TEXT NOT NULL,
    llm_provider        TEXT,
    llm_model           TEXT,
    canonical_hash      CHAR(64) NOT NULL,    -- Entity resolution merge key per user
    update_history      JSONB NOT NULL DEFAULT '[]'::jsonb, -- Audit trail of field updates over time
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
    embedding           VECTOR(768) NOT NULL, -- Dimension frozen per chosen model at Release 3
    content_hash        CHAR(64) NOT NULL,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    FOREIGN KEY (knowledge_item_id, user_id) REFERENCES knowledge_items(id, user_id) ON DELETE CASCADE
);

-- 6. User Experience, Feedback & Operations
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
    delivery_status     TEXT NOT NULL DEFAULT 'PENDING' CHECK (delivery_status IN ('PENDING', 'SENT', 'FAILED', 'CANCELLED')),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    FOREIGN KEY (knowledge_item_id, user_id) REFERENCES knowledge_items(id, user_id) ON DELETE CASCADE
);

CREATE TABLE audit_logs (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID, -- Nullable so deletion receipts survive user row removal
    actor_type          TEXT NOT NULL CHECK (actor_type IN ('USER', 'SYSTEM', 'ADMIN')),
    action              TEXT NOT NULL,
    resource_type       TEXT NOT NULL,
    resource_id         TEXT,
    metadata            JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
```

### 4.3 Indexes
```sql
CREATE UNIQUE INDEX uq_sources_user_norm_active ON sources (user_id, normalized_name) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_msg_fp_exact ON message_fingerprints (user_id, source_id, fingerprint_hash)
    WHERE fingerprint_type = 'EXACT_CLIENT';
CREATE INDEX idx_msg_fp_minute_bucket ON message_fingerprints (user_id, source_id, fingerprint_hash)
    WHERE fingerprint_type = 'MINUTE_BUCKET';

CREATE INDEX idx_messages_user_captured ON messages (user_id, captured_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_messages_user_source_captured ON messages (user_id, source_id, captured_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_messages_search_tsv ON messages USING GIN (search_tsv);

CREATE INDEX idx_outbox_pending ON outbox_events (available_at ASC) WHERE status = 'PENDING';
CREATE INDEX idx_outbox_locked ON outbox_events (locked_until) WHERE status = 'DISPATCHED';

CREATE INDEX idx_knowledge_user_cat_status ON knowledge_items (user_id, category, status, created_at DESC);
CREATE INDEX idx_knowledge_user_deadline ON knowledge_items (user_id, deadline_at) WHERE deadline_at IS NOT NULL AND status = 'ACTIVE';
CREATE INDEX idx_knowledge_canonical_hash ON knowledge_items (user_id, canonical_hash);
CREATE INDEX idx_knowledge_search_tsv ON knowledge_items USING GIN (search_tsv);

CREATE INDEX idx_knowledge_sources_msg ON knowledge_sources (message_id);
CREATE INDEX idx_notifications_pending ON notifications (scheduled_for ASC) WHERE delivery_status = 'PENDING';
```
*(HNSW/IVFFlat index on `knowledge_embeddings.embedding` is added in Release 3 once vector queries are benchmarked.)*

### 4.4 Deletion & Migration Semantics
* **Alembic Migrations:** Managed strictly by `extract_migrator` role via versioned SQL migrations (`alembic upgrade head`). Non-backwards-compatible changes use expand-and-contract two-step migrations so running API containers never break mid-deploy.
* **RLS Enforcement Scope:** `ENABLE ROW LEVEL SECURITY` and `FORCE ROW LEVEL SECURITY` apply to `user_devices`, `sources`, `source_permissions`, `import_jobs`, `messages`, `message_fingerprints`, `collection_events`, `outbox_events`, `knowledge_items`, `knowledge_sources`, `knowledge_embeddings`, `saved_items`, `user_feedback`, and `notifications`. `users` is queried by verified `firebase_uid` at auth middleware; `audit_logs` is append-only under system/service role; `outbox_events` is claimed exclusively via a `SECURITY DEFINER` function `claim_outbox_events(INT)` owned by the table owner and callable by `extract_dispatcher` (never exposed to `extract_app` API routes).
* **Source Deletion (`DELETE /api/v1/sources/{client_source_id}`):**
  1. Delete all `messages` (and cascading `message_fingerprints`, `knowledge_sources`) belonging to `(user_id, source_id)`.
  2. Emit an `outbox_events` entry (`RECOMPUTE_PROVENANCE_AFTER_DELETE`) listing impacted `knowledge_item_id`s.
  3. Worker checks remaining `knowledge_sources` count per impacted `knowledge_item`:
     * If `0` supporting messages remain -> delete `knowledge_item` (cascading `knowledge_embeddings`, `saved_items`, `notifications`).
     * If `>= 1` supporting messages remain from other authorized sources -> keep item and re-run deterministic validation on remaining provenance.

---

## 5. Android Synchronization Contract

### 5.1 Room v3 -> Room v4 Evolution (Executed in Step 5)
Existing Room v3 columns (`syncStatus`, `remoteId`, `capturedAt`, `source`, `normalizedText`) will be extended via `MIGRATION_3_4`:
* **`captured_messages` additions:** `clientMessageId TEXT NOT NULL`, `sourceId TEXT NOT NULL`, `retryCount INTEGER NOT NULL DEFAULT 0`, `lastSyncAttemptAt INTEGER`, `lastSyncError TEXT`, `deletedAt INTEGER`.
  * *Backfill invariant:* `MIGRATION_3_4` generates deterministic UUIDs for existing `target_groups` (`sourceId`), backfills `captured_messages.sourceId` by matching `LOWER(TRIM(captured_messages.groupName)) = LOWER(TRIM(target_groups.groupName))`, and creates archived/unmonitored `target_groups` entries for any orphaned historical messages so every message references a valid `sourceId`.
* **`target_groups` additions:** `sourceId TEXT NOT NULL` (UUID), `remoteId TEXT`, `syncStatus TEXT NOT NULL DEFAULT 'PENDING'`, `deletedAt INTEGER`.
* **New table `pending_deletions`:** `(id INTEGER PK, scope TEXT, clientResourceId TEXT, remoteId TEXT, wipeBeforeTimestamp INTEGER, createdAt INTEGER)` where `scope IN ('MESSAGE', 'SOURCE', 'WIPE_ALL')`, ensuring offline single deletes, group purges, and "Delete All" actions survive without creating thousands of individual tombstones.

### 5.2 API Versioning, Rate Limits & Standard Headers
* Base path: `/api/v1` (breaking changes bump to `/api/v2`).
* **Request Size & Rate Limits:** Max HTTP request body `1 MB`; max `100` items per batch; Redis token-bucket rate limits per authenticated `user_id` (`60 req/min` ingestion/sync, `30 req/min` search/feed).
* Required headers:
  * `Authorization: Bearer <firebase_id_token>`
  * `X-Device-Id: <client_device_uuid>` (verified non-revoked on every route except `PUT /api/v1/devices/me`)
  * `X-App-Version: <version_name>`
  * `Idempotency-Key: <request_uuid>` (for mutating batch endpoints; cached in Redis for `24h` mapped to `(user_id, route, body_sha256)`)

### 5.3 Source & Message Sync Endpoints

#### `POST /api/v1/sources/sync`
Synchronizes monitored groups and local source tombstones before uploading messages.
```json
{
  "sources": [
    {
      "client_source_id": "550e8400-e29b-41d4-a716-446655440000",
      "platform": "WHATSAPP",
      "display_name": "Engineering Internships 2026",
      "is_monitored": true,
      "llm_processing_allowed": true,
      "deleted_at": null
    }
  ]
}
```

#### `POST /api/v1/messages/batch` (Max 100 items / request)
```json
{
  "batch_id": "2c8d8f0e-4e92-45e9-8f56-31f6a662f001",
  "items": [
    {
      "client_message_id": "7f3f4a12-1e34-4a56-9123-abcdef012345",
      "client_source_id": "550e8400-e29b-41d4-a716-446655440000",
      "sender_name": "Alice",
      "message_text": "We have opened applications for AI interns...",
      "normalized_text": "We have opened applications for AI interns...",
      "source_type": "NOTIFICATION",
      "source_package": "com.whatsapp",
      "is_low_importance_channel": false,
      "message_timestamp": "2026-12-07T10:30:14.123Z",
      "captured_at": "2026-12-07T10:30:14.400Z",
      "client_fingerprint": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
    }
  ]
}
```

**Acknowledgement Response (`200 OK`):**
```json
{
  "batch_id": "2c8d8f0e-4e92-45e9-8f56-31f6a662f001",
  "server_time": "2026-12-07T10:30:15.100Z",
  "results": [
    {
      "client_message_id": "7f3f4a12-1e34-4a56-9123-abcdef012345",
      "status": "CREATED",
      "remote_id": "a1b2c3d4-0000-1111-2222-333344445555",
      "error_code": null
    }
  ]
}
```
Possible item `status` values:
* `CREATED`: Persisted + outbox event written -> Android sets `syncStatus = 'SYNCED'`, stores `remoteId`.
* `DUPLICATE`: Already present on server (matched `(user_id, client_message_id)`, `EXACT_CLIENT`, or cross-source `MINUTE_BUCKET`) -> Android sets `syncStatus = 'SYNCED'` and updates `remoteId`.
* `RETRYABLE_ERROR`: Transient failure -> Android keeps `syncStatus = 'PENDING'`, increments `retryCount`.
* `REJECTED_SOURCE_DELETED`: Source was deleted on another device (`sources.deleted_at IS NOT NULL`) -> Android stops retrying and purges/archives the stale local pending upload cleanly.
* `REJECTED_UNAUTHORIZED_SOURCE` / `VALIDATION_ERROR`: Permanent error -> Android marks `syncStatus = 'FAILED'`, records `lastSyncError`, skips further automatic retries.

#### `POST /api/v1/messages/deletions`
Processes client `pending_deletions` tombstones idempotently before Android deletes local tombstones.
```json
{
  "message_ids": ["7f3f4a12-1e34-4a56-9123-abcdef012345"],
  "source_wipes": ["550e8400-e29b-41d4-a716-446655440000"],
  "wipe_all_before": null
}
```
**Response (`200 OK`):** returns per-item acknowledgement (`DELETED` | `NOT_FOUND`) plus `provenance_recompute_queued: true`. Only acknowledged tombstones are cleared from Room `pending_deletions`.

#### `GET /api/v1/knowledge/feed` & `GET /api/v1/search`
Returns paginated opportunities scoped to the authenticated user using opaque keyset cursor pagination (`?cursor=<base64>&limit=20&category=...&status=ACTIVE`), returning `items[]` (including provenance `source_count` and supporting source names) and `next_cursor`.

### 5.4 Critical Sync Semantics
1. **Deterministic Sync Order (`SyncWorker`):** Every sync cycle executes sequentially: `1. PUT /api/v1/devices/me -> 2. POST /api/v1/sources/sync -> 3. POST /api/v1/messages/deletions -> 4. POST /api/v1/messages/batch` (max `100` items per batch, ordered `capturedAt ASC`).
2. **Strict Ack Rule:** Android **never** sets `syncStatus = 'SYNCED'` until it receives and parses a valid `results[]` item with `CREATED` or `DUPLICATE` matching `client_message_id`.
3. **Timeout After Server Commit:** If the HTTP socket times out after PostgreSQL commits, items remain `PENDING` locally. On the next `WorkManager` retry, the client sends the exact same `client_message_id` values. The server matches `UNIQUE (user_id, client_message_id)`, inserts nothing new, and returns `status = "DUPLICATE"` with the stored `remote_id`.
4. **Notification Fingerprinting vs. Upload Idempotency vs. Cross-Source Dedup:**
   * **Upload Idempotency Key:** `(user_id, client_message_id)` guarantees HTTP retries never duplicate rows.
   * **Exact Client Fingerprint:** `SHA-256(group|sender|raw_text|timestamp)` stored under `uq_msg_fp_exact` prevents duplicate ingestion across identical notification deliveries.
   * **Cross-Source Minute-Bucket Reconciliation:** `SHA-256(source_id|lower(trim(sender))|lower(normalized_text)|floor_to_minute(message_timestamp))` reconciles notification captures (`10:30:14`) with chat export backfill (`10:30:00`) **only when `existing.source_type != incoming.source_type`** (e.g., `NOTIFICATION` vs. `CHAT_EXPORT`). It is intentionally **not** enforced as a unique index within the same `source_type` so two legitimate identical replies (e.g., `"+1"`) within the same minute are not falsely dropped.
5. **Source-Deletion vs. Pending-Upload Race:** If Device A deletes a source (`sources.deleted_at IS NOT NULL`) while Device B was offline with pending messages, `/messages/batch` returns `REJECTED_SOURCE_DELETED` rather than resurrecting the deleted source. Pausing a source locally (`is_monitored = false`) still allows syncing already-captured authorized backlog if `deleted_at IS NULL` and `source_permissions` remain valid.
6. **Partial Batch Failures:** Because `results[]` returns per-item statuses, one malformed message never blocks the remaining 99 items in a batch.
7. **Sync Conflicts:**
   * `messages.message_text` is append-only/immutable -> conflicts do not occur (`DUPLICATE` wins).
   * `sources.is_monitored` / `display_name` uses last-writer-wins by `updated_at` timestamp, except explicit `deleted_at` always wins (`DELETE` dominates stale `UPDATE`).
8. **WorkManager Policy:** `SyncWorker` runs with `NetworkType.CONNECTED`, `BackoffPolicy.EXPONENTIAL` (`30s` initial, capped by WorkManager), triggered on new capture/import (debounced) + periodic 6h sweep.
9. **Pagination:** Read endpoints (`GET /api/v1/knowledge/feed`, `GET /api/v1/search`) use opaque keyset/cursor pagination (`?cursor=<base64>&limit=20`) returning `items[]` and `next_cursor`.

---

## 6. Transactional Outbox & Background Workers

### 6.1 Atomic Persistence + Outbox Relay (Neon Compute-Friendly)
1. In `POST /api/v1/messages/batch`, FastAPI validates ownership and runs a single PostgreSQL transaction:
   * Inserts non-duplicate `messages` + `message_fingerprints`.
   * Inserts one `outbox_events` record per new message (or batch context group) with `idempotency_key = "msg_ingest:{message_id}"` and `status = 'PENDING'`.
2. **Fast-Path Dispatch + Adaptive Outbox Sweeper (Avoids Tight Polling on Serverless Neon):**
   * Immediately **after** `COMMIT`, FastAPI attempts a best-effort Redis/Celery enqueue (and marks `DISPATCHED` if accepted). If Redis is unavailable or the API crashes post-commit, the `PENDING` row remains safely in PostgreSQL.
   * A recovery **Outbox Sweeper** running as `extract_dispatcher` invokes `SELECT * FROM claim_outbox_events(100);` using adaptive backoff (`2s` while active backlog exists, backing off to `60s–300s` when idle—avoiding `LISTEN/NOTIFY` over pooled connections and allowing Neon serverless compute to auto-suspend during zero-traffic periods). Inside the `SECURITY DEFINER` function:
   ```sql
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
       LIMIT p_batch_size
       FOR UPDATE SKIP LOCKED
   )
   RETURNING *;
   ```
3. Dispatcher enqueues Celery tasks to Redis (carrying `outbox_event_id` and `user_id`). If Redis is down, `claim_outbox_events` rolls back (or `locked_until` expires in 60s), leaving the event safely in PostgreSQL for automatic recovery when Redis returns. Every Celery worker subsequently sets `set_config('app.current_user_id', user_id, true)` inside its DB transaction before touching tenant tables.

### 6.2 Celery Worker Architecture
* **Queues:**
  * `ingest_rules` (CPU-fast deterministic normalization & candidate detection)
  * `llm_extract` (I/O-bound LLM API calls, rate-limited & concurrency-capped)
  * `knowledge_maintenance` (provenance recompute, deadline expiry, embeddings)
* **Idempotent Execution:** Every Celery task takes `outbox_event_id` and verifies `outbox_events.status != 'COMPLETED'` inside a DB transaction before applying side effects; duplicate delivery is a safe no-op.
* **Retries & Dead-Letter Queue:** Tasks retry up to `5` times with jittered exponential backoff (`10s, 30s, 90s, 270s, 600s`). After `max_attempts`, `outbox_events.status` transitions to `'DEAD_LETTER'` and `messages.processing_status` becomes `'FAILED'` for inspection/replay.
* **Resource Limits:** `--max-tasks-per-child=500`, soft/hard time limits (`soft_time_limit=45s`, `time_limit=60s` on LLM workers) to prevent hung provider connections from starving worker pools.

---

## 7. Intelligence Pipeline Contracts

### 7.1 Six-Stage Processing Pipeline
1. **Normalization:** Preserve `messages.message_text`; extract URLs, domains, emails, phone patterns, currency/stipend tokens, and candidate dates deterministically.
2. **Candidate Detection (Deterministic — Zero LLM):**
   * Evaluates rule signals (`OPPORTUNITY_KEYWORD`, `ACTION_PHRASE`, `DEADLINE_EXPRESSION`, `APPLICATION_URL`, `ORGANIZATION_HINT`, `ELIGIBILITY_PHRASE`).
   * Records explainable `candidate_reasons[]` JSON array.
   * Non-candidates transition to `STORED_NON_CANDIDATE`—**raw messages are never discarded**, preserving full searchability and replayability.
3. **Context Grouping (Evidence-Based Entity Resolution):**
   * Associates candidate messages within the same `(user_id, source_id)` using:
     * Shared normalized URL / domain
     * Explicit reply/quote cues or short follow-up Q&A patterns (`"Can 3rd year apply?" -> "Only final year"`)
     * Named organization/event overlap
     * Temporal proximity weighted by conversation cadence (not a brittle fixed 5-minute cutoff)
   * Emits a `ContextBundle(primary_message_id, supporting_message_ids[], source_id)` for extraction.
4. **Deterministic Fallback & Selective LLM Extraction:**
   * Deterministic extractors produce `PARTIAL` `knowledge_items` (obvious URLs, dates, categories) even when `source_permissions.llm_processing_allowed == FALSE`, ensuring privacy-strict users still receive rule-based discovery without external inference.
   * External LLM extraction runs **only** when `source_permissions.llm_processing_allowed == TRUE` AND candidate rules indicate missing/unstructured fields that deterministic rules cannot resolve reliably.
   * **PII Redaction Before External LLM Calls:** Replace raw `sender_name` values (which may contain unsaved phone numbers like `+91...`) with anonymized thread aliases (`Sender_1`, `Sender_2`) and scrub personal phone numbers unrelated to official application contacts before constructing prompts.
   * Skips extraction if `canonical_hash` / content fingerprint already has a valid `knowledge_item` at the current `(schema_version, prompt_version)`.
5. **Deterministic Factual Validation:**
   * Validates URL syntax/scheme (`https://`/`http://`) and domain sanity.
   * Verifies every extracted deadline is parseable ISO-8601 and checks whether `deadline_at < message_timestamp` (flags `EXPIRED` or `UNVERIFIED`).
   * Checks that extracted `organization`, `stipend`, and `application_url` tokens are grounded in the `ContextBundle` text; ungrounded hallucinations are nulled out and added to `unknown_fields`.
   * Sets `validation_quality` (`VERIFIED` | `PARTIAL` | `UNVERIFIED`) separately from model self-reported confidence.
6. **Duplicate & Update Resolution + Provenance:**
   * Computes `canonical_hash` from normalized `(category, organization, role/event_name, url_host_path)`.
   * If an active `knowledge_item` matches: append new `knowledge_sources` rows (`contribution_type = 'UPDATE'` or `'DUPLICATE_MERGE'`), record field diffs inside `knowledge_items.update_history` (`[{changed_at, field, old_value, new_value, message_id}]`), update fields only when supported by newer message timestamps, and retain provenance history.

### 7.2 Category Extraction Schemas (v1)
All schemas enforce `"additionalProperties": false`, `null` for missing values, `unknown_fields: list[str]`, and `supporting_message_ids: list[str]`.

* **`JOB_INTERNSHIP` / `REFERRAL_PLACEMENT`:**
  `organization`, `role`, `employment_type` (`INTERNSHIP|FULL_TIME|PART_TIME|REFERRAL|UNKNOWN`), `eligibility`, `skills[]`, `compensation`, `location`, `application_url`, `deadline_iso`.
* **`HACKATHON_EVENT` / `SCHOLARSHIP_PROGRAM`:**
  `event_name`, `organizer`, `event_type` (`HACKATHON|COMPETITION|WORKSHOP|CONFERENCE|SCHOLARSHIP|UNKNOWN`), `start_date_iso`, `end_date_iso`, `registration_deadline_iso`, `location_or_mode`, `registration_url`.
* **`LEARNING_RESOURCE` (Expansion):**
  `title`, `provider`, `resource_type` (`COURSE|TUTORIAL|DOCS|REPO|VIDEO|BOOK|UNKNOWN`), `topic`, `difficulty`, `url`, `cost`.
* **`TECH_KNOWLEDGE` (Expansion):**
  `topic`, `problem`, `explanation`, `solution`, `links[]`, `supporting_message_ids[]`.

---

## 8. LLM Provider Integration & Evaluation Framework

### 8.1 Provider-Independent Adapter
Extraction logic depends solely on an abstract interface (`backend/app/intelligence/llm/base.py`):

```python
from abc import ABC, abstractmethod
from pydantic import BaseModel

class LLMExtractionResult(BaseModel):
    parsed_payload: dict | None
    raw_text: str | None
    provider: str
    model_id: str
    input_tokens: int
    output_tokens: int
    estimated_cost_usd: float
    latency_ms: int
    refusal_reason: str | None = None
    schema_valid: bool

class LLMProvider(ABC):
    @abstractmethod
    async def extract(
        self,
        messages: list[dict],
        schema: dict,
        prompt_version: str,
        timeout_seconds: float = 30.0,
    ) -> LLMExtractionResult:
        ...
```

* **Implementations:**
  * `OpenRouterProvider`: Development & multi-model comparative experimentation (requires verifying upstream zero-retention/paid endpoint policies; **OpenRouter is strictly an LLM gateway, never an auth provider**).
  * `GeminiProvider`: Initial production candidate (direct Google Gemini Flash-class API with JSON schema structured output).
  * `OpenAIProvider`: Direct OpenAI structured-output benchmark baseline.
  * *Deferred:* Self-hosted LiteLLM proxy only when production traffic requires unified multi-provider fallback/routing.
* **Operational Guardrails:**
  * Model IDs, pricing tables, timeouts, and provider selection live in environment/config (`LLM_PROVIDER`, `LLM_MODEL_ID`), never hardcoded in pipeline modules.
  * PII minimization: scrub phone numbers/emails unrelated to opportunity applications before sending prompts externally; never transmit unselected groups or non-consenting sources.
  * Per-user daily token budget enforced prior to `llm_extract` dispatch; API keys stay exclusively in backend secrets (`.env`/secret manager), **never in the Android APK**.

### 8.2 Evaluation Dataset & Ablation Benchmarking
* **Dataset Source & Governance:** Built from authorized, consented Extract messages (starting with **100–200** manually annotated messages, scaling to **500–1,000+**). Synthetic edge-case items must be explicitly flagged `is_synthetic = true` and excluded from headline real-world metrics.
* **Anonymization & Isolation:** Strip phone numbers, sender names, and group identifiers; store datasets outside the production database and exclude from public Git (`eval_datasets/`).
* **Split Integrity:** Split strictly by `(source_group_id, thread_id)` into `dev` and `holdout` sets so overlapping messages never leak across splits.
* **Coverage Requirements:** Relevant vs. chatter, single vs. fragmented multi-message opportunities, duplicates/forwards/updates, expired vs. active items, and **English, Hindi, and Telugu** (including code-mixed) messages.
* **Required Benchmark Matrix:**
  1. Rules Only
  2. Rules + LLM (`OpenRouter` / `Gemini` / `OpenAI` candidates)
  3. Rules + Context Grouping + LLM
  4. Rules + Context Grouping + Embeddings + LLM (Release 3)
* **Measured Metrics:** Candidate Precision/Recall, Field-level Extraction Accuracy, Context Grouping F1, Duplicate Merge Accuracy, Provenance Coverage, Retrieval Recall@K, Groundedness, Schema Compliance Rate, p95 Latency, and **Cost per Validated Result**.

---

## 9. Retrieval, Ranking & Lifecycle (Phased)
* **Release 1–2 Search:** PostgreSQL `search_tsv` (GIN) + structured SQL filters (`category`, `status`, `deadline_at`, `source_id`) ranked by text rank + deadline urgency + recency.
* **Release 3 Hybrid Retrieval:** Pretrained embeddings stored in `knowledge_embeddings` (`pgvector`) combined with PostgreSQL FTS via weighted/Reciprocal Rank Fusion (RRF), plus source-grounded natural-language Q&A displaying exact `knowledge_sources` citations.
* **Lifecycle Scheduler:** Periodic Celery beat job transitions `ACTIVE` items past `deadline_at` to `EXPIRED` (archived, not deleted), while keeping `LEARNING_RESOURCE` and `TECH_KNOWLEDGE` active without deadline expiry.

---

## 10. Unresolved Decisions & Risks (Explicitly Recorded)

1. **Android `ACTION_SEND` Single-Message Parsing Gap:** `WhatsAppChatExportParser` currently expects timestamped export lines; single copied messages forwarded via Android Share Sheet need a dedicated single-message handler/dialog path in Step 5.
2. **Gemini vs. OpenAI vs. OpenRouter Data Retention Verification:** Before routing pilot user messages to any external provider, verify paid zero-data-retention terms for the specific model endpoint and document them in user-facing privacy disclosures.
3. **Multilingual Rule Coverage (Hindi / Telugu / Code-Mixed):** Deterministic candidate rules and date extraction must be evaluated against real multilingual student group messages in the initial 100–200 sample dataset before locking regex patterns.
4. **Notification Permission & OEM Kill Mitigation:** Physical device testing across Samsung/Xiaomi/Pixel OEMs is still pending from P0; aggressive OEM battery killing may require user-guided "Unrestricted Battery" prompt in onboarding.
5. **Embedding Model & Dimension Freeze:** `VECTOR(768)` in `knowledge_embeddings` is a placeholder until Release 3 embedding selection (`768` vs `1536` dimensions) is benchmarked on the holdout set.

---

## 11. Step 3 Architecture Review Log

| Finding | Type | Resolution Applied in This TDD |
| :--- | :--- | :--- |
| `sources` soft-delete (`deleted_at`) conflicted with table-level `UNIQUE (user_id, normalized_name)`, blocking group reconnection after deletion | Contradiction | Replaced with partial unique index `uq_sources_user_norm_active ... WHERE deleted_at IS NULL` (Section 4.3). |
| `FORCE ROW LEVEL SECURITY` on `outbox_events` would block cross-tenant Outbox Dispatcher polling (`0` rows returned when `app.current_user_id` unset) | Contradiction | Introduced `extract_dispatcher` + `SECURITY DEFINER claim_outbox_events(INT)` scoped exclusively to claiming `outbox_events` (Sections 3.3, 4.4, 6.1). |
| Single-column FK `knowledge_sources` / `saved_items` / `user_feedback` could allow cross-tenant row linking in privileged workers | Security Risk | Enforced composite `UNIQUE (id, user_id)` and composite foreign keys including `user_id` across child tables (Section 4.2). |
| `UNIQUE` constraint on `MINUTE_BUCKET` fingerprints would falsely drop distinct identical replies (e.g. `"+1"`) within the same minute | Edge Case / Bug | Restricted `EXACT_CLIENT` to unique index; made `MINUTE_BUCKET` non-unique and applied only cross-source (`NOTIFICATION` vs `CHAT_EXPORT`) (Sections 4.3, 5.4). |
| `POST /api/v1/messages/deletions` lacked bulk wipe tombstone contract and `SyncWorker` ordering | Sync Edge Case | Added `source_wipes` + `wipe_all_before` tombstones, `pending_deletions` Room v4 schema, `REJECTED_SOURCE_DELETED`, and strict 4-step sync sequence (Sections 5.1, 5.3, 5.4). |
| Missing request/body size caps, rate limits, and `X-Device-Id` revocation verification | Security Risk | Added `16,384`-char message check, `1 MB` body cap, Redis per-user rate limits, `Idempotency-Key` replay cache, and `is_revoked` enforcement (Sections 3.3, 4.2, 5.2). |
| `messages.sender_name` may contain unsaved phone numbers leaked to external LLMs; `llm_processing_allowed=FALSE` lacked discovery fallback | Security / Product | Required `Sender_N` alias anonymization + phone scrubbing before LLM calls and deterministic `PARTIAL` extraction fallback when LLM opt-in is `FALSE` (Section 7.1). |
| Room v3 messages only store `groupName` without `sourceId`, risking sync breakage on `MIGRATION_3_4` | Sync / Migration | Specified deterministic `sourceId` backfill and orphaned-group handling in `MIGRATION_3_4` (Section 5.1). |

