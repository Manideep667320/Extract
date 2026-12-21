# Extract Backend Foundation (FastAPI · Neon PostgreSQL · Redis · Celery)

## Local Setup

1. **Create `.env` from template** (at repository root `Extract/.env`):
   ```powershell
   Copy-Item ..\.env.example ..\.env
   ```
   Fill in your Neon direct and pooled URLs, Redis URL, and Firebase Admin credentials.

2. **Run Alembic migrations on Neon (using the DIRECT unpooled URL):**
   ```powershell
   cd backend
   .\.venv\Scripts\python.exe -m alembic upgrade head
   ```

3. **Create restricted runtime roles on Neon (one-time setup):**
   Execute [init_neon_roles.sql](scripts/init_neon_roles.sql) against your Neon branch as `neondb_owner` (after replacing placeholder passwords), then configure `DATABASE_URL` with `extract_app` on Neon's `-pooler` endpoint and `DISPATCHER_DATABASE_URL` with `extract_dispatcher`.

4. **Start Redis + API + Outbox Sweeper + Celery Worker:**
   * With Docker Compose (using Neon for PostgreSQL):
     ```powershell
     docker compose up -d redis api outbox_sweeper celery_worker
     ```
   * Or run API locally against `.venv` + Redis container:
     ```powershell
     docker compose up -d redis
     .\.venv\Scripts\python.exe -m uvicorn app.main:app --reload
     ```

## Verification

* **Unit & API tests (SQLite async harness):**
  ```powershell
  .\.venv\Scripts\python.exe -m pytest -v
  ```
* **Live Neon / PostgreSQL RLS integration test:**
  Set `TEST_POSTGRES_DIRECT_URL` and `TEST_POSTGRES_APP_URL` (pointing to a Neon dev branch or `postgres_local` running `alembic upgrade head` + `init_neon_roles.sql`), then run:
  ```powershell
  .\.venv\Scripts\python.exe -m pytest tests/test_postgres_rls.py -v
  ```
