
import csv
import io
import secrets

from client import require
from identity import object_id
from documents import store, read_payload


def run(ctx):
    client, senior = ctx.owner, ctx.senior
    district = ctx.district
    marker = "Проверка " + secrets.token_hex(16)
    rows = {place: store(client, district, place, marker) for place in range(1, 3)}

    for place, row in rows.items():
        require(
            read_payload(client, place, object_id(row)) == marker,
            "Document roundtrip failed",
        )

    asset = client.post(
        "/api/assets",
        {
            "district_id": district,
            "designation": "QF-" + secrets.token_hex(8),
            "type": "switch",
            "parameters": {"voltage_kv": 10},
            "restrictions": "Проверить заземление перед работами.",
        },
    )
    updated = client.put(
        "/api/assets/" + object_id(asset),
        {**asset, "designation": asset["designation"] + "A"},
    )
    require(
        updated["version"] == asset["version"] + 1
        and updated["designation"] == asset["designation"] + "A"
        and updated["restrictions"] == asset["restrictions"],
        "Asset update lost its data or version",
    )

    client.put("/api/assets/" + asset["id"], asset, expected=(409,))

    found = client.items("/api/assets", params={"q": updated["designation"]})
    require(any(row.get("id") == asset["id"] for row in found), "Asset search failed")

    exported = client.get("/api/assets/export", raw=True).decode("utf-8-sig")
    require(
        any(
            row["id"] == asset["id"] and row["restrictions"] == asset["restrictions"]
            for row in csv.DictReader(io.StringIO(exported))
        ),
        "Asset export failed",
    )

    shift = senior.post(
        "/api/shifts/" + object_id(rows[2]) + "/accept", {"version": rows[2]["version"]}
    )
    require(
        shift["status"] == "accepted" and shift["summary"] == marker,
        "Shift acceptance failed",
    )
    require(read_payload(client, 2, shift["id"]) == marker, "Shift detail differs")
    client.persisted("/api/shifts/" + shift["id"], shift)

    audit = client.items("/api/audit")
    require(any(row.get("entity_id") == asset["id"] for row in audit), "Audit event missing")
    ctx.asset = updated
    ctx.incident = rows[1]
