# Extract — Personal Information Intelligence Platform

**Extract** is an Android-first personal information intelligence platform that turns scattered messages from user-authorized WhatsApp groups and chat exports into structured, searchable, deadline-aware knowledge.

Instead of reproducing noisy chat streams, Extract separates **message collection**, **information intelligence**, and **opportunity discovery** across an offline-first Kotlin/Compose Android client and a tenant-isolated FastAPI + PostgreSQL + Redis/Celery backend.

> **Current Status:** Steps 1–7 (Android P0 collection & sync, Neon PostgreSQL + RLS backend, Outbox + Celery intelligence pipeline, Discover/Search/Saved/Detail UX, and editorial multi-screen UI redesign) are implemented. **Step 8** (production deployment, physical Android OEM QA, evaluation dataset benchmarking, and load testing) is next. See [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md) for details.

---

## Key Capabilities

### 1. Multi-Source Authorized Ingestion (Android)
- **Live Notification Capture:** `WhatsAppNotificationListener` (`NotificationListenerService`) reads incoming group notifications from WhatsApp (`com.whatsapp`) and WhatsApp Business (`com.whatsapp.w4b`) while rejecting 1:1 chats and unselected groups.
- **Backfill Imports:** Supports `.txt` / `.zip` WhatsApp chat exports (`WhatsAppChatExportParser`) and Android `ACTION_SEND` / `ACTION_VIEW` shares (`CorpusImporter`, `MainActivity`).
- **Two-Stage Deduplication:** Separates raw `messageText` from `normalizedText` (`TextNormalizer`), computes SHA-256 fingerprints (`CryptoUtils`), and enforces uniqueness via in-memory LRU (`NotificationDeduplicator`) plus SQLite / PostgreSQL constraints.
- **Reliable Offline Sync:** Room database (`AppDatabase` v5 with explicit migrations and `exportSchema = true`) stores `PENDING` rows and `pending_deletions` tombstones (`MESSAGE`, `SOURCE`, `WIPE_ALL`) synchronized via WorkManager (`SyncWorker`) + Retrofit using server acknowledgements before marking records `SYNCED`.

### 2. Intelligence & Extraction Pipeline (Backend)
- **Modular Pipeline (`backend/app/intelligence/`):**
  1. **Normalization:** Preserves raw message text while deriving cleaned text and extracting URLs/signals.
  2. **Deterministic Candidate Detection:** Rules and regex extract obvious URLs, dates, compensation, eligibility, and category cues without sending casual chatter to an LLM.
  3. **Evidence-Anchored Context Grouping:** Groups multi-message threads using explicit URL/org/token overlap, direct Q&A signals, and candidate cues rather than blind time windows alone.
  4. **Selective PII-Scrubbed LLM Extraction:** Pluggable `LLMProvider` adapters (`OpenRouterProvider`, `GeminiProvider`, `OpenAIProvider`) run only when a source has `llm_processing_allowed = TRUE`, deterministic rules leave gaps, and daily Redis token budgets permit — scrubbing third-party phone numbers (`Sender_N` / `[PHONE_REDACTED]`) before external inference.
  5. **Grounding Validation & Provenance:** Verifies extracted claims against supporting messages (`VERIFIED`, `PARTIAL`, `UNVERIFIED`), leaves missing fields `null`/unstated, and links canonical `knowledge_items` back to original messages via `knowledge_sources`.

### 3. Five-Destination Android Product UX
Redesigned around a unified **Stone Paper** (light) / **Charcoal Ink** (dark) editorial system (`WhatsAppCollectorTheme`):
- **Discover (`DiscoverScreen`):** Compact, borderless event rows with category icon tiles, `EEE, d MMM` deadline indicators, organization/source attribution, quick bookmark toggles, circular `Due 7d` urgent badge control, and a horizontal `Active communities` carousel for one-tap source filtering.
- **Search (`SearchScreen`):** Rounded search bar, staggered multi-row category chips (`All`, `Jobs & Intern`, `Referrals`, `Hackathons`, `Scholarships`, `Learning`, `Tech Notes`), `Recent & upcoming` horizontal highlight cards, scannable results, and matching raw message snippets.
- **Saved (`SavedScreen`):** Triage pills (`All`, `Alerts`, `With notes`, `Due 7d`) and integrated bookmark cards showing active reminder badges and personal notes.
- **Sources (`SourcesScreen` / `GroupManagementScreen`):** Circular Corpus & Import header controls, active notification group scanner (`GroupPickerBottomSheet`), per-group monitoring switches, and opt-in `Allow AI Extraction` toggles.
- **Profile (`ProfileScreen`):** Firebase Auth account card (Google Sign-In & Email), live Notification Listener status pill, Notification Access & `POST_NOTIFICATIONS` permissions, Cloud Sync controls (with collapsible developer server URL config), privacy wipe/account deletion controls, and `DiagnosticsScreen`.
- **Detail Sheet (`OpportunityDetailSheet`):** Structured 2-column extracted facts, `Open Link`, bookmark + WorkManager `DeadlineReminderWorker` scheduling, personal notes, left-accented `Source provenance` message blocks, update timeline, and extraction quality feedback.

---

## System Architecture

```
┌─────────────────────────────────────────────────────────────────────────┐
│ Android App (Kotlin · Jetpack Compose · Hilt · Room v5 · WorkManager)   │
│  • NotificationListenerService (WA / W4B) + Chat Export (.txt/.zip)     │
│  • Local Room DB (messages, target_groups, pending_deletions, items)    │
│  • Firebase Auth (ID Token) ──► Retrofit Sync & Knowledge API Client    │
└────────────────────────────────────┬────────────────────────────────────┘
                                     │ HTTPS + Bearer Firebase ID Token
                                     ▼
┌─────────────────────────────────────────────────────────────────────────┐
│ FastAPI Modular Monolith (backend/app/)                                 │
│  • Modules: identity · sources · ingestion · knowledge · outbox         │
│  • Firebase Admin SDK verification + tenant context (RLS + X-Device-Id) │
│  • Single PG Transaction: insert messages + insert outbox_events        │
└───────────────┬────────────────────────────────────────┬────────────────┘
                │                                        │
                ▼                                        ▼
┌───────────────────────────────┐        ┌────────────────────────────────┐
│ Neon PostgreSQL 16+           │        │ Redis 7 + Celery Workers       │
│  • Pooler runtime (extract_app│        │  • Broker & result backend     │
│    with NOBYPASSRLS + RLS)    │◄──────►│  • Per-user API rate limiting  │
│  • Direct URL (Alembic +      │        │  • Daily LLM token budgets     │
│    extract_dispatcher Sweeper)│        │  • ingest_rules & maintenance  │
│  • pgvector & FTS ready       │        │    queues + outbox_sweeper     │
└───────────────────────────────┘        └────────────────────────────────┘
```

---

## Technology Stack

| Layer | Technology | Purpose |
| :--- | :--- | :--- |
| **Android** | Kotlin, Jetpack Compose (Material 3), Hilt | Native UI, reactive state, dependency injection |
| **Android Storage & Jobs** | Room v5 (`exportSchema = true`), WorkManager, Retrofit + OkHttp | Offline-first corpus, 4-step deletion-safe sync, deadline reminders |
| **Authentication** | Firebase Auth (Android Google/Email) + Firebase Admin SDK (FastAPI) | Verified identity claims (`user_id` derived strictly server-side) |
| **Backend API** | Python 3.12, FastAPI, Pydantic v2, SQLAlchemy Async (`asyncpg`) | Modular monolith with tenant isolation & payload guardrails |
| **Database** | Neon PostgreSQL (pooled runtime + direct Alembic migrations) | Relational schema, JSONB attributes, Row-Level Security (`RLS`) |
| **Async & Controls** | Redis 7, Celery, PostgreSQL Transactional Outbox (`FOR UPDATE SKIP LOCKED`) | Durable background extraction, adaptive polling, rate limits, token budgets |
| **LLM Integration** | Provider-independent `LLMProvider` (`OpenRouter`, `Gemini`, `OpenAI`) | Selective structured extraction with grounding validation |

---

## Repository Structure

```text
Extract/
├── app/                                # Native Android application (Kotlin + Compose)
│   ├── schemas/.../AppDatabase/        # Exported Room schemas (3.json, 4.json, 5.json)
│   └── src/main/java/com/extract/whatsappcollector/
│       ├── auth/                       # Firebase Google Sign-In & token provider
│       ├── core/                       # Constants, CryptoUtils, TextNormalizer, Dispatchers
│       ├── data/                       # Room entities/DAOs/migrations, Retrofit API, Repositories
│       ├── di/                         # Hilt modules (AppModule)
│       ├── domain/                     # Domain models, repository contracts, CorpusImporter
│       ├── service/                    # WhatsAppNotificationListener, Parsers, Deduplicator
│       ├── sync/                       # SyncWorker, SyncEngine, DeadlineReminderWorker
│       └── ui/                         # Discover, Search, Saved, Sources, Profile, DetailSheet, Theme
├── backend/                            # FastAPI + Celery + Alembic backend
│   ├── alembic/versions/               # 20261210_0001_initial_schema.py
│   ├── app/
│   │   ├── core/                       # Config, Neon async engine/RLS, security, rate limiting
│   │   ├── db/                         # SQLAlchemy ORM models & schemas
│   │   ├── intelligence/               # Normalizer, candidate rules, context grouper, LLM adapters, eval harness
│   │   └── modules/                    # identity, sources, ingestion, knowledge, outbox
│   ├── scripts/init_neon_roles.sql     # Least-privilege Neon roles (extract_app, extract_dispatcher)
│   ├── tests/                          # Pytest API, pipeline, outbox, evaluation & Neon RLS tests
│   ├── Dockerfile
│   ├── docker-compose.yml              # redis, api, outbox_sweeper, celery_worker, optional local-db
│   └── pyproject.toml
├── docs/BACKEND_TDD.md                 # End-to-end backend & intelligence technical design contract
├── DECISIONS.md                        # Architectural Decision Records (ADR-001 .. ADR-019)
├── IMPLEMENTATION_STATUS.md            # Milestone tracker & verified checkpoints
└── .env.example                        # Environment configuration template (never commit .env)
```

---

## Notification Capture Constraints & Edge Cases

Android does not allow third-party apps to read WhatsApp's private local database directly. Extract documents and exposes these OS constraints transparently in **Profile -> Collection diagnostics**:

1. **Muted with "Show Notifications" enabled:** Android lowers channel importance (`IMPORTANCE_LOW`); Extract captures the message and logs `LOW_IMPORTANCE_CHANNEL`.
2. **Muted with "Show Notifications" disabled / Active foreground chat:** WhatsApp suppresses system notifications, so Android does not invoke `NotificationListenerService`. Use `.txt` / `.zip` chat export or Android Share (`ACTION_SEND`) in **Sources** to backfill.
3. **Notification dismissed / interrupted:** Android triggers `onNotificationRemoved(..., reason)`; Extract records `NOTIFICATION_REMOVED` with the OS removal reason without logging message bodies or sender names.

---

## Setup & Verification

### Backend (FastAPI + Neon + Redis + Celery)

1. **Configure `.env` at repository root** (never commit secrets or `firebase-service-account.json`):
   ```powershell
   Copy-Item .env.example .env
   ```
   Fill in Neon's **pooled** (`DATABASE_URL`), **direct** (`DIRECT_DATABASE_URL`), and **dispatcher** (`DISPATCHER_DATABASE_URL`) URLs, `REDIS_URL`, Firebase credentials, and any optional LLM API keys (`OPENROUTER_API_KEY`, `GEMINI_API_KEY`, `OPENAI_API_KEY`).

2. **Apply Alembic migrations and Neon roles:**
   ```powershell
   cd backend
   .\.venv\Scripts\python.exe -m alembic upgrade head
   ```
   Run [backend/scripts/init_neon_roles.sql](backend/scripts/init_neon_roles.sql) on your Neon branch as `neondb_owner` (one-time role setup for `extract_app` and `extract_dispatcher`).

3. **Run services via Docker Compose:**
   ```powershell
   cd backend
   docker compose up -d --build redis api outbox_sweeper celery_worker
   ```
   *(See [backend/README.md](backend/README.md) for running `uvicorn` locally against `.venv` and running `pytest` / `test_postgres_rls.py`.)*

### Android App

1. **Prerequisites:** Android Studio (SDK 26–34, `compileSdk = 34`), Java 17+, and `app/google-services.json` (matching `applicationId = "com.company.extract"` when enabling Firebase Auth; debug builds still compile cleanly in `AuthState.NotConfigured` mode without it).
2. **Backend URL configuration:**
   - Default (cloud): `https://extract-5iz7.onrender.com/` (`Constants.DEFAULT_BACKEND_BASE_URL`).
   - Local testing overrides under **Profile → Cloud Sync → Developer & server settings**: tap `Emulator` (`http://10.0.2.2:8000/`) or `USB Local` (`http://127.0.0.1:8000/` with `adb reverse tcp:8000 tcp:8000`), or `Cloud` to switch back.
3. **Run unit tests, lint, and debug APK build:**
   ```powershell
   .\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain
   ```
   *(On JDK 24 Windows setups where Maven Central TLS handshakes drop, set `$env:GRADLE_OPTS = "-Djdk.tls.client.protocols=TLSv1.2"` before running Gradle.)*
   - Last verified run: **9 suites / 33 Android unit tests passed** (`0` failures, `0` skipped), `lintDebug` and `assembleDebug` exited `0`.

---

## Documentation

- [docs/BACKEND_TDD.md](docs/BACKEND_TDD.md) — Canonical database schema, RLS isolation, sync contract, transactional outbox, and intelligence pipeline specs
- [DECISIONS.md](DECISIONS.md) — Architectural Decision Records (`ADR-001` through `ADR-019`)
- [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md) — Milestone completion matrix and remaining Step 8 hardening checklist
- [backend/README.md](backend/README.md) — Backend local setup, Neon roles, and Pytest instructions
