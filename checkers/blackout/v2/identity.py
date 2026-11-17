"""Fresh accounts and domain fixtures, isolated for every checker action."""

import secrets
import time
from uuid import UUID

from client import require


def object_id(row):
    value = row["id"]
    require(isinstance(value, str) and str(UUID(value)) == value, "Invalid object identifier")

    return value


def credentials():
    return {
        "email": f"operator-{secrets.token_hex(16)}@example.test",
        "password": secrets.token_urlsafe(30),
    }


def register(client, account):
    me = client.post(
        "/api/auth/register",
        {
            **account,
            "name": "Диспетчер " + secrets.token_hex(4),
            "organization_name": "Электросети " + secrets.token_hex(8),
        },
    )

    client.organization = object_id(me["organizations"][0])

    return me["user"]


def prepare(client):
    account = credentials()
    user = register(client, account)
    client.put(
        "/api/members/" + object_id(user),
        {
            "roles": ["org_admin", "engineer", "dispatcher"],
            "all_districts": True,
            "district_ids": [],
            "enabled": True,
        },
    )
    district = client.post("/api/districts", {"name": "Район " + secrets.token_hex(5)})

    return {
        **account,
        "organization_id": client.organization,
        "district_id": object_id(district),
        "user_id": object_id(user),
    }


def new_asset(client, district, restrictions="Проверить заземление перед работами."):
    return client.post(
        "/api/assets",
        {
            "district_id": district,
            "designation": "QF-" + secrets.token_hex(8),
            "type": "switch",
            "parameters": {"voltage_kv": 10},
            "restrictions": restrictions,
        },
    )


def wait_status(client, path, expected):
    deadline = time.monotonic() + 12

    while True:
        row = client.get(path)

        if row["status"] == expected and not row.get("pending_command"):
            return row

        require(time.monotonic() < deadline, "Workflow did not reach " + expected)
        time.sleep(0.025)
