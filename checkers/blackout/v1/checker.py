#!/usr/bin/env python3
"""Five independent flag stores; all access goes through the public HTTP API."""

import csv
import hashlib
import io
import json
import secrets
import signal
import time
from uuid import UUID, uuid4

from gornilo import CheckRequest, GetRequest, NewChecker, PutRequest, Verdict, VulnChecker

from client import Client, require

checker = NewChecker()
ACTION_TIMEOUT = 50  # Leave ten seconds of the one-minute round for scheduling.
FLAGPLACES = (
    ("asset", "restrictions"),
    ("incident", "description"),
    ("switching", "steps[0].condition"),
    ("shift", "summary"),
    ("file", "content"),
)


def guarded(operation):
    def timeout(signum, frame):
        raise Verdict.DOWN("Checker action exceeded 50 seconds")

    previous = signal.signal(signal.SIGALRM, timeout)
    signal.setitimer(signal.ITIMER_REAL, ACTION_TIMEOUT)
    try:
        return operation()
    except (KeyError, IndexError, TypeError, ValueError, UnicodeError, csv.Error):
        # Only protocol parsing is done here; private state is validated separately.
        raise Verdict.MUMBLE("Unexpected response structure")
    finally:
        signal.setitimer(signal.ITIMER_REAL, 0)
        signal.signal(signal.SIGALRM, previous)


def object_id(row):
    value = row["id"]
    require(isinstance(value, str) and str(UUID(value)) == value, "Invalid object identifier")
    return value


def credentials():
    return {"email": f"operator-{secrets.token_hex(16)}@example.test",
            "password": secrets.token_urlsafe(30)}


def register(client, account):
    me = client.post("/api/auth/register", {
        **account, "name": "Диспетчер " + secrets.token_hex(4),
        "organization_name": "Электросети " + secrets.token_hex(8),
    })
    client.organization = object_id(me["organizations"][0])
    return me["user"]


def prepare(client):
    account = credentials()
    user = register(client, account)
    client.put("/api/members/" + object_id(user), {
        "roles": ["org_admin", "engineer", "dispatcher"],
        "all_districts": True, "district_ids": [], "enabled": True,
    })
    district = client.post("/api/districts", {"name": "Район " + secrets.token_hex(5)})
    return {**account, "organization_id": client.organization,
            "district_id": object_id(district)}


def new_asset(client, district, restrictions="Проверить заземление перед работами."):
    return client.post("/api/assets", {
        "district_id": district, "designation": "QF-" + secrets.token_hex(8),
        "type": "switch", "parameters": {"voltage_kv": 10}, "restrictions": restrictions,
    })


def store(client, district, place, payload):
    if place == 4:
        return client.post("/api/shifts", {"district_id": district, "summary": payload})
    asset = new_asset(client, district, payload if place == 1 else "Проверить заземление перед работами.")
    if place == 1:
        return asset
    if place == 2:
        return client.post("/api/incidents", {
            "district_id": district, "asset_id": object_id(asset),
            "title": "Осмотр выключателя " + secrets.token_hex(5),
            "description": payload, "priority": "normal", "affected_consumers": 3,
        })
    if place == 3:
        return client.post("/api/switching", {
            "district_id": district, "title": "План переключения " + secrets.token_hex(5),
            "steps": [{"asset_id": object_id(asset), "action": "open", "condition": payload}],
        })
    if place == 5:
        data = payload.encode("utf-8")
        row = client.request("POST", "/api/files", data=data,
                             params={"owner_type": "asset", "owner_id": object_id(asset)},
                             headers={"Content-Type": "text/plain", "X-File-Name": "inspection.txt"},
                             expected=(201,))
        require(row["status"] == "ready" and row["sha256"] == hashlib.sha256(data).hexdigest()
                and row["size_bytes"] == len(data), "File upload integrity check failed")
        return row
    raise Verdict.CHECKER_ERROR("Unknown flagplace")


def read_payload(client, place, identifier, missing=False):
    if place == 1:
        return client.get("/api/assets/" + identifier, missing=missing)["restrictions"]
    if place == 2:
        return client.get("/api/incidents/" + identifier, missing=missing)["description"]
    if place == 3:
        return client.get("/api/switching/" + identifier, missing=missing)["steps"][0]["condition"]
    if place == 4:
        # There is no GET /api/shifts/:id. One organization per put keeps the
        # document inside the 500-row list limit even after thousands of rounds.
        for row in client.items("/api/shifts", missing=missing):
            if row.get("id") == identifier:
                return row["summary"]
        if missing:
            raise Verdict.CORRUPT("Stored shift is missing")
        raise Verdict.MUMBLE("Created shift is missing")
    if place == 5:
        content = client.get("/api/files/" + identifier + "/content", raw=True, missing=missing)
        try:
            return content.decode("utf-8")
        except UnicodeError:
            if missing:
                raise Verdict.CORRUPT("Stored file content was modified")
            raise Verdict.MUMBLE("Uploaded file content was modified")
    raise Verdict.CHECKER_ERROR("Unknown flagplace")


def load_state(request):
    try:
        state = json.loads(request.flag_id)
        if not isinstance(state, dict) or state["version"] != 1 or state["place"] != request.vuln_id:
            raise ValueError()
        for field in ("organization_id", "object_id"):
            UUID(state[field])
        for field in ("email", "password", "prefix", "suffix"):
            if not isinstance(state[field], str) or not state[field]:
                raise ValueError()
        return state
    except (ValueError, TypeError, KeyError, AttributeError):
        raise Verdict.CHECKER_ERROR("Invalid private flag state")


def put_flag(request: PutRequest) -> Verdict:
    def operation():
        with Client(request.hostname) as client:
            state = prepare(client)
            prefix = "Запись осмотра " + secrets.token_hex(12) + "\nКонтрольная отметка: "
            suffix = "\nПодтверждено диспетчером. " + secrets.token_hex(12)
            payload = prefix + request.flag + suffix
            row = store(client, state["district_id"], request.vuln_id, payload)
            identifier = object_id(row)
            require(read_payload(client, request.vuln_id, identifier) == payload,
                    "Stored document differs from submitted document")
            state.update(version=1, place=request.vuln_id, object_id=identifier,
                         prefix=prefix, suffix=suffix)
            # Public routing identifiers only. Neither flag nor password is public.
            public = {"organization_id": client.organization,
                      "type": FLAGPLACES[request.vuln_id - 1][0], "id": identifier,
                      "email": state["email"]}
            return Verdict.OK_WITH_FLAG_ID(json.dumps(public, separators=(",", ":")),
                                           json.dumps(state, separators=(",", ":")))
    return guarded(operation)


def get_flag(request: GetRequest) -> Verdict:
    state = load_state(request)

    def operation():
        with Client(request.hostname) as client:
            client.post("/api/auth/login", {"email": state["email"], "password": state["password"]},
                        missing=True)
            client.organization = state["organization_id"]
            actual = read_payload(client, request.vuln_id, state["object_id"], missing=True)
            if actual != state["prefix"] + request.flag + state["suffix"]:
                raise Verdict.CORRUPT("Stored flag or surrounding document was modified")
            return Verdict.OK()
    return guarded(operation)


def wait_status(client, path, expected):
    deadline = time.monotonic() + 12
    while True:
        row = client.get(path)
        if row["status"] == expected and not row.get("pending_command"):
            return row
        require(time.monotonic() < deadline, "Workflow did not reach " + expected)
        time.sleep(0.25)


@checker.define_check
def check_service(request: CheckRequest) -> Verdict:
    def operation():
        with Client(request.hostname) as client, Client(request.hostname) as senior:
            require(client.get("/health/live")["status"] == "alive", "Invalid liveness response")
            require(client.get("/health/ready")["status"] == "ready", "Service is not ready")
            state = prepare(client)
            district = state["district_id"]
            marker = "Проверка " + secrets.token_hex(16)
            rows = {place: store(client, district, place, marker) for place in range(1, 6)}
            for place, row in rows.items():
                require(read_payload(client, place, object_id(row)) == marker,
                        "Document roundtrip failed")

            asset = rows[1]
            updated = client.put("/api/assets/" + object_id(asset),
                                 {**asset, "designation": asset["designation"] + "A"})
            require(updated["version"] == asset["version"] + 1, "Asset update lost its version")
            found = client.items("/api/assets", params={"q": updated["designation"]})
            require(any(row.get("id") == asset["id"] for row in found), "Asset search failed")
            exported = client.get("/api/assets/export", raw=True).decode("utf-8-sig")
            require(any(row["id"] == asset["id"] and row["restrictions"] == marker
                        for row in csv.DictReader(io.StringIO(exported))), "Asset export failed")
            graph = client.post("/api/topology", {"district_id": district,
                "nodes": [{"id": asset["id"], "x": 0, "y": 0}], "edges": []})
            published = client.post("/api/topology/" + object_id(graph) + "/publish",
                                    {"version": graph["version"]})
            require(published["status"] == "published", "Topology publication failed")

            user = register(senior, credentials())
            client.post("/api/members", {"email": user["email"], "roles": ["senior_dispatcher"],
                        "all_districts": True, "district_ids": []})
            senior.organization = client.organization
            path = "/api/switching/" + object_id(rows[3])
            approved = senior.post(path + "/approve", {"version": rows[3]["version"]})
            require(approved["status"] == "approved", "Switching approval failed")
            client.post(path + "/actions", {"command_id": str(uuid4()),
                        "version": approved["version"], "action": "start"})
            running = wait_status(client, path, "running")
            command = {"command_id": str(uuid4()), "version": running["version"],
                       "action": "confirm_step", "comment": "Положение проверено",
                       "conditions_confirmed": True, "observed_state": "open"}
            client.post(path + "/actions", command)
            client.post(path + "/actions", command)  # Idempotent replay of a command.
            wait_status(client, path, "completed")
            shift = senior.post("/api/shifts/" + object_id(rows[4]) + "/accept",
                                {"version": rows[4]["version"]})
            require(shift["status"] == "accepted" and shift["summary"] == marker,
                    "Shift acceptance failed")
            audit = client.items("/api/audit")
            require(any(row.get("entity_id") == asset["id"] for row in audit), "Audit event missing")
            client.post("/api/auth/logout", {})
            client.post("/api/auth/login", {"email": state["email"], "password": state["password"]})
            require(read_payload(client, 1, asset["id"]) == marker, "Document lost after login")
            return Verdict.OK()
    return guarded(operation)


class FlagChecker(VulnChecker):
    put = staticmethod(put_flag)
    get = staticmethod(get_flag)


for kind, field in FLAGPLACES:
    checker.define_vuln(f"{kind}.{field}: JSON organization_id/type/id/email")(FlagChecker)


if __name__ == "__main__":
    checker.run()
