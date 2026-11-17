"""Original flag stores, assets, switching, shifts, topology and audit."""

import csv
import io
import secrets
from uuid import uuid4

from client import require
from identity import object_id, wait_status
from documents import store, read_payload


def run(ctx):
    client, senior = ctx.owner, ctx.senior
    district = ctx.district
    marker = "Проверка " + secrets.token_hex(16)
    rows = {place: store(client, district, place, marker) for place in range(1, 6)}

    for place, row in rows.items():
        require(
            read_payload(client, place, object_id(row)) == marker,
            "Document roundtrip failed",
        )

    asset = rows[1]
    updated = client.put(
        "/api/assets/" + object_id(asset),
        {**asset, "designation": asset["designation"] + "A"},
    )
    require(
        updated["version"] == asset["version"] + 1
        and updated["designation"] == asset["designation"] + "A"
        and updated["restrictions"] == marker,
        "Asset update lost its data or version",
    )

    client.put("/api/assets/" + asset["id"], asset, expected=(409,))

    found = client.items("/api/assets", params={"q": updated["designation"]})
    require(any(row.get("id") == asset["id"] for row in found), "Asset search failed")

    exported = client.get("/api/assets/export", raw=True).decode("utf-8-sig")
    require(
        any(
            row["id"] == asset["id"] and row["restrictions"] == marker
            for row in csv.DictReader(io.StringIO(exported))
        ),
        "Asset export failed",
    )
    graph = client.post(
        "/api/topology",
        {
            "district_id": district,
            "nodes": [{"id": asset["id"], "x": 0, "y": 0}],
            "edges": [],
        },
    )
    published = client.post(
        "/api/topology/" + object_id(graph) + "/publish", {"version": graph["version"]}
    )
    require(published["status"] == "published", "Topology publication failed")
    client.persisted("/api/topology/" + graph["id"], published)

    path = "/api/switching/" + object_id(rows[3])
    client.post(path + "/approve", {"version": rows[3]["version"]}, expected=(403,))
    approved = senior.post(path + "/approve", {"version": rows[3]["version"]})
    changed = client.put(path, {**rows[3], "title": "Уточнение"})
    require(
        changed["status"] == "draft"
        and changed["approved_by"] is None
        and changed["title"] == "Уточнение"
        and changed["steps"] == rows[3]["steps"],
        "Editing switching did not invalidate approval",
    )
    client.post(
        path + "/actions",
        {"command_id": str(uuid4()), "version": changed["version"], "action": "start"},
        expected=(409,),
    )
    approved = senior.post(path + "/approve", {"version": changed["version"]})
    require(approved["status"] == "approved", "Switching approval failed")
    client.persisted(path, approved)
    client.post(
        path + "/actions",
        {"command_id": str(uuid4()), "version": approved["version"], "action": "start"},
    )

    running = wait_status(client, path, "running")
    command = {
        "command_id": str(uuid4()),
        "version": running["version"],
        "action": "confirm_step",
        "comment": "Положение проверено",
        "conditions_confirmed": True,
        "observed_state": "open",
    }
    client.post(path + "/actions", command)
    client.post(path + "/actions", command)  # Idempotent replay of a command.
    wait_status(client, path, "completed")
    shift = senior.post(
        "/api/shifts/" + object_id(rows[4]) + "/accept", {"version": rows[4]["version"]}
    )
    require(
        shift["status"] == "accepted" and shift["summary"] == marker,
        "Shift acceptance failed",
    )

    require(read_payload(client, 4, shift["id"]) == marker, "Shift detail differs")
    client.persisted("/api/shifts/" + shift["id"], shift)
    require(
        client.persisted("/api/topology/" + graph["id"], published)["status"] == "published",
        "Topology detail differs",
    )
    client.post("/api/failed-messages/" + str(uuid4()) + "/replay", {}, expected=(404,))

    audit = client.items("/api/audit")

    require(any(row.get("entity_id") == asset["id"] for row in audit), "Audit event missing")
    ctx.asset = updated
    ctx.incident = rows[2]
