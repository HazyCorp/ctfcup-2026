
import hashlib
import secrets
from client import require
from identity import object_id, new_asset
from outcomes import Failure as Verdict

FLAGPLACES = (
    ("shift", "summary"),
    ("file", "content"),
)


def store(client, district, place, payload):
    if place == 1:
        return client.post("/api/shifts", {"district_id": district, "summary": payload})

    asset = new_asset(client, district, "Проверить заземление перед работами.")

    if place == 2:
        data = payload.encode("utf-8")
        row = client.request(
            "POST",
            "/api/files",
            data=data,
            params={"owner_type": "asset", "owner_id": object_id(asset)},
            headers={"Content-Type": "text/plain", "X-File-Name": "inspection.txt"},
            expected=(201,),
        )
        require(
            row["status"] == "ready"
            and row["sha256"] == hashlib.sha256(data).hexdigest()
            and row["size_bytes"] == len(data),
            "File upload integrity check failed",
        )

        return row

    raise Verdict.CHECKER_ERROR("Unknown flagplace")


def read_payload(client, place, identifier, missing=False):
    try:
        return _read_payload(client, place, identifier, missing)
    except (KeyError, IndexError, TypeError):
        if missing:
            raise Verdict.CORRUPT("Stored flag field is missing or damaged")
        raise Verdict.MUMBLE("Stored document field is missing or damaged")


def _read_payload(client, place, identifier, missing):
    if place == 1:
        rows = client.items("/api/shifts", missing=missing)
        for row in rows:
            if row.get("id") == identifier:
                detail = client.get("/api/shifts/" + identifier, missing=missing)
                consistent = (detail["summary"].startswith(row["summary"])
                              if row.get("summary_truncated") else detail["summary"] == row["summary"])
                if not consistent:
                    error = Verdict.CORRUPT if missing else Verdict.MUMBLE
                    raise error("Shift list and detail disagree")
                return detail["summary"]

        if len(rows) == 500:
            return client.get("/api/shifts/" + identifier, missing=missing)["summary"]

        if missing:
            raise Verdict.CORRUPT("Stored shift is missing")

        raise Verdict.MUMBLE("Created shift is missing")

    if place == 2:
        content = client.get("/api/files/" + identifier + "/content", raw=True, missing=missing)

        try:
            return content.decode("utf-8")
        except UnicodeError:
            if missing:
                raise Verdict.CORRUPT("Stored file content was modified")

            raise Verdict.MUMBLE("Uploaded file content was modified")

    raise Verdict.CHECKER_ERROR("Unknown flagplace")
