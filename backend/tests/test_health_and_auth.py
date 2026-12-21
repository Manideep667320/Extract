from uuid import uuid4

from app.core.config import normalize_asyncpg_url, normalize_sync_psycopg_url


async def test_health_live(client):
    resp = await client.get("/health/live")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ok"}


async def test_auth_rejects_missing_invalid_and_revoked_tokens(client):
    assert (await client.get("/api/v1/auth/me")).status_code == 401
    assert (await client.get("/api/v1/auth/me", headers={"Authorization": "Bearer bad-token"})).status_code == 401

    revoked = await client.get("/api/v1/auth/me", headers={"Authorization": "Bearer token-revoked"})
    assert revoked.status_code == 401
    assert revoked.json()["detail"]["code"] == "TOKEN_REVOKED"


async def test_auth_me_provisions_user_and_device_lifecycle(client):
    headers_a = {"Authorization": "Bearer token-user-a"}
    me1 = await client.get("/api/v1/auth/me", headers=headers_a)
    assert me1.status_code == 200
    user_id = me1.json()["id"]

    # Calling again returns the same internal user ID
    me2 = await client.get("/api/v1/auth/me", headers=headers_a)
    assert me2.status_code == 200
    assert me2.json()["id"] == user_id

    # Unregistered device cannot sync sources
    dev_id = str(uuid4())
    unreg = await client.post(
        "/api/v1/sources/sync",
        headers={**headers_a, "X-Device-Id": dev_id},
        json={"sources": []},
    )
    assert unreg.status_code == 403
    assert unreg.json()["detail"]["code"] == "DEVICE_NOT_REGISTERED"

    # Register device
    reg = await client.put(
        "/api/v1/devices/me",
        headers=headers_a,
        json={"client_device_id": dev_id, "device_name": "Pixel 8", "os_version": "14", "app_version": "1.0.0"},
    )
    assert reg.status_code == 200
    server_dev_id = reg.json()["id"]

    # Sync works with registered device
    ok_sync = await client.post(
        "/api/v1/sources/sync",
        headers={**headers_a, "X-Device-Id": dev_id},
        json={"sources": []},
    )
    assert ok_sync.status_code == 200

    # User B cannot revoke User A's device
    headers_b = {"Authorization": "Bearer token-user-b"}
    assert (await client.post(f"/api/v1/devices/{server_dev_id}/revoke", headers=headers_b)).status_code == 404

    # User A revokes device -> sync and re-registration blocked
    rev = await client.post(f"/api/v1/devices/{server_dev_id}/revoke", headers=headers_a)
    assert rev.status_code == 200
    assert rev.json()["is_revoked"] is True

    blocked = await client.post(
        "/api/v1/sources/sync",
        headers={**headers_a, "X-Device-Id": dev_id},
        json={"sources": []},
    )
    assert blocked.status_code == 403
    assert blocked.json()["detail"]["code"] == "DEVICE_REVOKED"


def test_neon_url_normalizers():
    neon_pooled = "postgresql://extract_app:secret@ep-cool-pooler.us-east-2.aws.neon.tech/neondb?sslmode=require&channel_binding=require"
    async_url, connect_args = normalize_asyncpg_url(neon_pooled)
    assert async_url.startswith("postgresql+asyncpg://")
    assert "sslmode" not in async_url
    assert "channel_binding" not in async_url
    assert connect_args["ssl"] == "require"
    assert connect_args["statement_cache_size"] == 0

    neon_direct = "postgres://neondb_owner:secret@ep-cool.us-east-2.aws.neon.tech/neondb?sslmode=require"
    sync_url = normalize_sync_psycopg_url(neon_direct)
    assert sync_url.startswith("postgresql+psycopg://")
    assert "sslmode=require" in sync_url
