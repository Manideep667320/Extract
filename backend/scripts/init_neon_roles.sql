-- Run once on Neon (connected as neondb_owner via DIRECT connection) AFTER `alembic upgrade head`.
-- Replace the placeholder passwords before executing! Never commit real passwords.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'extract_app') THEN
        CREATE ROLE extract_app WITH LOGIN PASSWORD 'CHANGE_ME_APP_PASSWORD'
            NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'extract_dispatcher') THEN
        CREATE ROLE extract_dispatcher WITH LOGIN PASSWORD 'CHANGE_ME_DISPATCHER_PASSWORD'
            NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
    END IF;
END
$$;

GRANT USAGE ON SCHEMA public TO extract_app, extract_dispatcher;

-- Runtime FastAPI & Celery worker role (subject to FORCE ROW LEVEL SECURITY)
GRANT SELECT, INSERT, UPDATE, DELETE ON
    users,
    user_devices,
    sources,
    source_permissions,
    import_jobs,
    messages,
    message_fingerprints,
    collection_events,
    outbox_events,
    knowledge_items,
    knowledge_sources,
    knowledge_embeddings,
    saved_items,
    user_feedback,
    notifications
TO extract_app;

GRANT INSERT, SELECT ON audit_logs TO extract_app;
REVOKE EXECUTE ON FUNCTION claim_outbox_events(INT) FROM PUBLIC, extract_app;

-- Narrow Outbox Sweeper role (can ONLY invoke claim_outbox_events, zero access to messages/knowledge)
GRANT EXECUTE ON FUNCTION claim_outbox_events(INT) TO extract_dispatcher;
