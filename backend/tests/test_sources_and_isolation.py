from uuid import uuid4


async def _register_device(client, token: str) -> str:
    dev_id = str(uuid4())
    resp = await client.put(
        "/api/v1/devices/me",
        headers={"Authorization": f"Bearer {token}"},
        json={"client_device_id": dev_id, "device_name": "TestPhone"},
    )
    assert resp.status_code == 200
    return dev_id


async def test_sources_tenant_isolation_and_soft_delete_reconnect(client):
    dev_a = await _register_device(client, "token-user-a")
    dev_b = await _register_device(client, "token-user-b")
    headers_a = {"Authorization": "Bearer token-user-a", "X-Device-Id": dev_a}
    headers_b = {"Authorization": "Bearer token-user-b", "X-Device-Id": dev_b}

    src_a_id = str(uuid4())
    sync_a = await client.post(
        "/api/v1/sources/sync",
        headers=headers_a,
        json={
            "sources": [
                {
                    "client_source_id": src_a_id,
                    "platform": "WHATSAPP",
                    "display_name": "\u200EEngineering Internships 2026\u200F",
                    "is_monitored": True,
                    "llm_processing_allowed": True,
                }
            ]
        },
    )
    assert sync_a.status_code == 200
    assert sync_a.json()["sources"][0]["normalized_name"] == "engineering internships 2026"

    # User B sees 0 sources and cannot delete User A's source
    list_b = await client.get("/api/v1/sources", headers=headers_b)
    assert list_b.status_code == 200
    assert list_b.json() == []

    del_b = await client.delete(f"/api/v1/sources/{src_a_id}", headers=headers_b)
    assert del_b.status_code == 404

    # User A deletes source, then reconnects the exact same group name with a new client_source_id
    del_a = await client.delete(f"/api/v1/sources/{src_a_id}", headers={"Authorization": "Bearer token-user-a"})
    assert del_a.status_code == 200
    assert del_a.json()["status"] == "DELETED"

    new_src_a_id = str(uuid4())
    reconnect = await client.post(
        "/api/v1/sources/sync",
        headers=headers_a,
        json={
            "sources": [
                {
                    "client_source_id": new_src_a_id,
                    "platform": "WHATSAPP",
                    "display_name": "Engineering Internships 2026",
                    "is_monitored": True,
                }
            ]
        },
    )
    assert reconnect.status_code == 200
    assert reconnect.json()["sources"][0]["client_source_id"] == new_src_a_id

    list_a = await client.get("/api/v1/sources", headers={"Authorization": "Bearer token-user-a"})
    assert len(list_a.json()) == 1
    assert list_a.json()[0]["client_source_id"] == new_src_a_id
