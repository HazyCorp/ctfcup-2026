
import secrets
from gornilo import Verdict
from client import require
from identity import new_asset, object_id


def store(client, district, place, payload):
    if place == 2:
        return client.post("/api/shifts", {"district_id": district, "summary": payload})
    asset = new_asset(client, district)
    return client.post(
        "/api/incidents",
        {
            "district_id": district,
            "asset_id": object_id(asset),
            "title": "Осмотр выключателя " + secrets.token_hex(5),
            "description": payload,
            "priority": "normal",
            "affected_consumers": 3,
        },
    )


def read_payload(client, place, identifier, missing=False):
    try:
        return _read_payload(client, place, identifier, missing)
    except (KeyError, IndexError, TypeError):
        if missing:
            raise Verdict.CORRUPT("Stored flag field is missing or damaged")
        raise Verdict.MUMBLE("Stored document field is missing or damaged")


def _read_payload(client, place, identifier, missing):
    if place == 1:
        return client.get("/api/incidents/" + identifier, missing=missing)["description"]
    if place == 2:
        rows = client.items("/api/shifts", missing=missing)
        for row in rows:
            if row.get("id") == identifier:
                if row.get("summary_truncated"):
                    return client.get("/api/shifts/" + identifier, missing=missing)["summary"]
                return row["summary"]
        if len(rows) == 500:
            return client.get("/api/shifts/" + identifier, missing=missing)["summary"]
        if missing:
            raise Verdict.CORRUPT("Stored shift is missing")
        raise Verdict.MUMBLE("Created shift is missing")
    raise Verdict.CHECKER_ERROR("Unknown flagplace")
