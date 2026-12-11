"""Device-code sign-in (the TV app): start → approve on /activate → poll."""

import pytest
from httpx import AsyncClient

from app.auth import USER_CODE_ALPHABET, USER_CODE_LENGTH


async def _start(client: AsyncClient, name: str = "Jamarr TV · Test") -> dict:
    response = await client.post("/api/auth/device/start", json={"client_name": name})
    assert response.status_code == 200
    return response.json()


async def _poll(client: AsyncClient, device_code: str):
    return await client.post("/api/auth/device/poll", json={"device_code": device_code})


@pytest.mark.asyncio
async def test_start_issues_codes(client: AsyncClient, db):
    started = await _start(client)

    assert started["verification_path"] == "/activate"
    assert started["interval"] == 5
    assert started["expires_in"] == 600
    assert len(started["device_code"]) >= 40
    left, right = started["user_code"].split("-")
    code = left + right
    assert len(code) == USER_CODE_LENGTH
    assert set(code) <= set(USER_CODE_ALPHABET)

    row = await db.fetchrow("SELECT * FROM auth_device_code")
    assert row["user_code"] == code
    assert row["client_name"] == "Jamarr TV · Test"
    # Only the hash of the device code is stored.
    assert row["device_code_hash"] != started["device_code"]


@pytest.mark.asyncio
async def test_poll_pending_then_slow_down(client: AsyncClient, db):
    started = await _start(client)

    first = await _poll(client, started["device_code"])
    assert first.status_code == 202
    assert first.json() == {"status": "authorization_pending"}

    second = await _poll(client, started["device_code"])
    assert second.status_code == 429
    assert second.json()["detail"] == "slow_down"


@pytest.mark.asyncio
async def test_approve_signs_the_device_in_once(auth_client: AsyncClient, db):
    started = await _start(auth_client)

    # The user types it however they like: lower case, no dash.
    typed = started["user_code"].replace("-", "").lower()
    lookup = await auth_client.get("/api/auth/device", params={"user_code": typed})
    assert lookup.status_code == 200
    assert lookup.json()["client_name"] == "Jamarr TV · Test"
    assert lookup.json()["user_code"] == started["user_code"]

    approved = await auth_client.post(
        "/api/auth/device/approve", json={"user_code": typed}
    )
    assert approved.status_code == 200

    # The device has no session of its own yet.
    auth_client.cookies.clear()
    device = await _poll(auth_client, started["device_code"])
    assert device.status_code == 200
    body = device.json()
    assert body["username"] == "testuser"
    assert body["access_token"]
    assert "jamarr_refresh" in device.cookies

    # The device's refresh cookie is a real session.
    refreshed = await auth_client.post("/api/auth/refresh")
    assert refreshed.status_code == 200

    # A device code works once.
    again = await _poll(auth_client, started["device_code"])
    assert again.status_code == 410
    assert again.json()["detail"] == "expired_token"


@pytest.mark.asyncio
async def test_denied_code_is_refused(auth_client: AsyncClient, db):
    started = await _start(auth_client)

    denied = await auth_client.post(
        "/api/auth/device/deny", json={"user_code": started["user_code"]}
    )
    assert denied.status_code == 200

    poll = await _poll(auth_client, started["device_code"])
    assert poll.status_code == 403
    assert poll.json()["detail"] == "access_denied"

    # A decided code can't be approved afterwards.
    late = await auth_client.post(
        "/api/auth/device/approve", json={"user_code": started["user_code"]}
    )
    assert late.status_code == 404


@pytest.mark.asyncio
async def test_expired_code(auth_client: AsyncClient, db):
    started = await _start(auth_client)
    await db.execute(
        "UPDATE auth_device_code SET expires_at = NOW() - INTERVAL '1 minute'"
    )

    assert (await _poll(auth_client, started["device_code"])).status_code == 410
    lookup = await auth_client.get(
        "/api/auth/device", params={"user_code": started["user_code"]}
    )
    assert lookup.status_code == 404
    approve = await auth_client.post(
        "/api/auth/device/approve", json={"user_code": started["user_code"]}
    )
    assert approve.status_code == 404


@pytest.mark.asyncio
async def test_unknown_codes(auth_client: AsyncClient, db):
    assert (await _poll(auth_client, "not-a-device-code")).status_code == 410
    lookup = await auth_client.get("/api/auth/device", params={"user_code": "AAAAAA"})
    assert lookup.status_code == 404


@pytest.mark.asyncio
async def test_approving_needs_a_signed_in_user(client: AsyncClient, db):
    started = await _start(client)
    code = started["user_code"]

    assert (await client.get("/api/auth/device", params={"user_code": code})).status_code == 401
    assert (await client.post("/api/auth/device/approve", json={"user_code": code})).status_code == 401
    assert (await client.post("/api/auth/device/deny", json={"user_code": code})).status_code == 401


@pytest.mark.asyncio
async def test_inactive_user_is_refused_at_poll(auth_client: AsyncClient, db):
    started = await _start(auth_client)
    await auth_client.post("/api/auth/device/approve", json={"user_code": started["user_code"]})
    await db.execute('UPDATE "user" SET is_active = FALSE WHERE username = $1', "testuser")

    poll = await _poll(auth_client, started["device_code"])
    assert poll.status_code == 403


@pytest.mark.parametrize(
    "a,b,same",
    [
        ("192.168.50.10", "192.168.50.20", True),   # one LAN
        ("203.0.113.7", "203.0.113.7", True),      # one public IP (NAT)
        ("192.168.50.10", "192.168.51.20", False),  # another subnet
        ("203.0.113.7", "198.51.100.2", False),    # elsewhere on the internet
        ("10.0.0.5", "203.0.113.7", False),
        (None, "192.168.50.1", False),
        ("unknown", "192.168.50.1", False),
    ],
)
def test_same_network(a, b, same):
    from app.api.auth import _same_network

    assert _same_network(a, b) is same


@pytest.mark.asyncio
async def test_lookup_says_whether_the_device_is_on_this_network(auth_client: AsyncClient, db):
    started = await _start(auth_client)
    lookup = await auth_client.get("/api/auth/device", params={"user_code": started["user_code"]})
    # The test client is the same address that started the code.
    assert lookup.json()["same_network"] is True

    await db.execute("UPDATE auth_device_code SET ip = '198.51.100.2'")
    lookup = await auth_client.get("/api/auth/device", params={"user_code": started["user_code"]})
    assert lookup.json()["same_network"] is False
