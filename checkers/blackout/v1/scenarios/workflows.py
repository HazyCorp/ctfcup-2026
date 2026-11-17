"""Work orders, planned outages, topology and binary attachments."""

import hashlib
from datetime import datetime, timedelta, timezone
from uuid import uuid4

from client import require
from identity import new_asset, wait_status


def at(minutes):
    return (datetime.now(timezone.utc) + timedelta(minutes=minutes)).isoformat()


def command(client, path, row, action, **fields):
    client.post(
        path + "/actions",
        {"version": row["version"], "command_id": str(uuid4()), "action": action, **fields},
    )


def run(ctx):
    owner, lead = ctx.owner, ctx.lead
    asset = new_asset(owner, ctx.district)
    incident = owner.post(
        "/api/incidents",
        {
            "district_id": ctx.district,
            "asset_id": asset["id"],
            "title": "Кабель",
            "priority": "normal",
            "description": "Осмотр",
        },
    )
    incident = owner.put("/api/incidents/" + incident["id"], {**incident, "description": "Ремонт"})
    require(incident["description"] == "Ремонт", "Incident update failed")
    incident_data = "Приложение к аварии".encode("utf-8")
    attachment = owner.request(
        "POST",
        "/api/files",
        data=incident_data,
        params={"owner_type": "incident", "owner_id": incident["id"]},
        headers={"X-File-Name": "incident.txt", "Content-Type": "text/plain"},
        expected=(201,),
    )
    require(
        owner.get("/api/files/" + attachment["id"] + "/content", raw=True) == incident_data,
        "Incident attachment corrupted",
    )
    require(
        any(
            row["id"] == attachment["id"]
            for row in owner.items(
                "/api/files", params={"owner_type": "incident", "owner_id": incident["id"]}
            )
        ),
        "Incident attachment missing from list",
    )
    body = {
        "district_id": ctx.district,
        "asset_ids": [asset["id"]],
        "assignee_id": ctx.lead_user,
        "title": "Наряд",
        "incident_id": incident["id"],
    }
    row = owner.post("/api/workorders", body)
    owner.post("/api/workorders", body, expected=(409,))
    path = "/api/workorders/" + row["id"]
    row = wait_status(owner, path, "assigned")
    command(lead, path, row, "accept")
    row = wait_status(owner, path, "accepted")

    # Cross the nginx in-memory request buffer and check exact bytes and digest.
    data = bytes(range(256)) * 600
    upload = str(uuid4())
    kwargs = {
        "data": data,
        "params": {"owner_type": "workorder", "owner_id": row["id"]},
        "headers": {"X-Upload-Id": upload, "X-File-Name": "report.bin"},
    }
    file = lead.request("POST", "/api/files", expected=(201,), **kwargs)
    require(lead.request("POST", "/api/files", **kwargs) == file, "Upload replay differs")
    lead.request("POST", "/api/files", expected=(409,), **{**kwargs, "data": b"different"})
    content, headers = owner.get(
        "/api/files/" + file["id"] + "/content", raw=True, with_headers=True
    )
    require(
        content == data
        and file["sha256"] == hashlib.sha256(data).hexdigest()
        and headers.get("X-Content-SHA256") == file["sha256"],
        "Binary attachment corrupted",
    )
    require(
        any(f["id"] == file["id"] for f in owner.items("/api/files", params=kwargs["params"])),
        "Attachment missing from list",
    )

    command(lead, path, row, "report", comment="Испытано", file_id=file["id"])
    row = wait_status(owner, path, "reported")
    command(owner, path, row, "close", comment="Принято")
    row = wait_status(owner, path, "closed")
    require(
        row["report_file_id"] == file["id"] and len(row["history"]) == 4,
        "Workorder report/history mismatch",
    )
    require(
        owner.get("/api/incidents/" + incident["id"])["status"] == "resolved",
        "Workorder did not resolve its incident",
    )

    # Completed work must release its equipment reservation.
    outage = owner.post(
        "/api/planned-outages",
        {
            "district_id": ctx.district,
            "title": "Отключение",
            "asset_ids": [asset["id"]],
            "scheduled_start": at(-2),
            "scheduled_end": at(60),
        },
    )
    path = "/api/planned-outages/" + outage["id"]
    row = wait_status(owner, path, "scheduled")
    command(owner, path, row, "activate", comment="Начало")
    row = wait_status(owner, path, "active")
    command(owner, path, row, "complete", comment="Восстановлено")
    wait_status(owner, path, "completed")

    source = owner.post(
        "/api/assets", {"district_id": ctx.district, "designation": "ПС", "type": "substation"}
    )
    consumer = owner.post(
        "/api/assets", {"district_id": ctx.district, "designation": "Дом", "type": "consumer"}
    )
    nodes = [{"id": a["id"], "x": i * 100, "y": 0} for i, a in enumerate((source, asset, consumer))]
    edges = [
        {"id": "a", "source": source["id"], "target": asset["id"]},
        {"id": "b", "source": asset["id"], "target": consumer["id"]},
    ]
    graph = owner.post(
        "/api/topology", {"district_id": ctx.district, "nodes": nodes, "edges": edges}
    )
    path = "/api/topology/" + graph["id"]
    nodes = [{**node, "y": 50} for node in nodes]
    graph = owner.put(path, {**graph, "nodes": nodes, "edges": edges})
    require(graph["nodes"] == nodes and graph["edges"] == edges, "Topology edit lost its graph")
    impact = owner.post(path + "/impact", {"disabled_asset_ids": [asset["id"]]})
    require(impact["disconnected_consumers"] == [consumer["id"]], "Topology impact is incorrect")
    graph = owner.post(path + "/publish", {"version": graph["version"]})
    owner.persisted(path, graph)
    owner.put(path, {**graph, "nodes": nodes, "edges": edges}, expected=(409,))


def check_lists(ctx):
    owner = ctx.owner
    collections = (
        "assets",
        "incidents",
        "workorders",
        "switching",
        "topology",
        "planned-outages",
        "shifts",
    )

    def check_collection(collection):
        with owner.fork() as client:
            require(bool(client.items("/api/" + collection)), "Domain list is empty: " + collection)

    list(ctx.read_pool.map(check_collection, collections))
    require(
        b"event: invalidate" in owner.get("/api/events", raw=True, first_event=True),
        "SSE event missing",
    )
    require(owner.get("/api/diagnostics")["status"] == "ready", "Diagnostics failed")
    require(owner.items("/api/failed-messages") == [], "Checker operations produced failed jobs")


def cancellation_checks(ctx):
    owner = ctx.owner
    asset = new_asset(owner, ctx.district)
    order_body = {
        "district_id": ctx.district,
        "asset_ids": [asset["id"]],
        "assignee_id": ctx.lead_user,
        "title": "Отменяемый наряд",
    }
    order = owner.post("/api/workorders", order_body)
    path = "/api/workorders/" + order["id"]
    row = wait_status(owner, path, "assigned")
    command(owner, path, row, "cancel", comment="Отмена наряда")
    wait_status(owner, path, "cancelled")

    outage = owner.post(
        "/api/planned-outages",
        {
            "district_id": ctx.district,
            "title": "Будущее отключение",
            "asset_ids": [asset["id"]],
            "scheduled_start": at(120),
            "scheduled_end": at(180),
        },
    )
    path = "/api/planned-outages/" + outage["id"]
    row = wait_status(owner, path, "scheduled")
    owner.post(
        path + "/actions",
        {
            "version": row["version"],
            "command_id": str(uuid4()),
            "action": "activate",
            "comment": "Рано",
        },
        expected=(409,),
    )
    command(owner, path, row, "cancel", comment="Отмена отключения")
    wait_status(owner, path, "cancelled")

    program = owner.post(
        "/api/switching",
        {
            "district_id": ctx.district,
            "title": "Отмена программы",
            "steps": [{"asset_id": asset["id"], "action": "open", "condition": "Проверено"}],
        },
    )
    path = "/api/switching/" + program["id"]
    row = ctx.senior.post(path + "/approve", {"version": program["version"]})
    command(owner, path, row, "start")
    row = wait_status(owner, path, "running")
    command(owner, path, row, "cancel", comment="Отмена программы")
    wait_status(owner, path, "cancelled")
