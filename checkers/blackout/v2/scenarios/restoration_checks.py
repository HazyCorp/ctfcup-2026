"""Independent reads of stable restoration states, with all assertions retained."""

from client import require
from datetime import datetime
from scenarios.restoration_data import ROOT
from scenarios.workflows import at


def read_parallel(ctx, requests):
    def read(item):
        name, (path, options) = item
        with ctx.owner.fork() as client:
            result = client.get(ROOT + path, **options)
            if isinstance(result, dict) and "items" in result:
                require(
                    isinstance(result["items"], list)
                    and all(isinstance(row, dict) for row in result["items"]),
                    "Invalid object list",
                )
            return name, result

    return dict(ctx.read_pool.map(read, requests.items()))


def check_ready(ctx, path, plan):
    rows = read_parallel(
        ctx,
        {
            "history": (path, {}),
            "plans": ("/plans", {}),
            "analysis": (path + "/analysis", {}),
        },
    )
    require(
        any(row["message"] == "Материалы на складе" for row in rows["history"]["updates"]),
        "Plan history lost its comment",
    )
    require(
        any(row["id"] == plan["id"] for row in rows["plans"]["items"]),
        "Plan list omitted the plan",
    )
    analysis = rows["analysis"]
    require(
        analysis["ready"] and analysis["planned_cost"] == 40, "Readiness/cost calculation failed"
    )
    first, second = analysis["tasks"]
    require(
        second["blocked_by"] == [first["id"]]
        and datetime.fromisoformat(second["earliest_start"])
        >= datetime.fromisoformat(first["earliest_finish"])
        and analysis["materials"][0]["required"] == 8
        and analysis["materials"][0]["shortage"] == 0,
        "Dependency schedule or material analysis is incorrect",
    )


def check_approved(ctx, path, plan):
    rows = read_parallel(
        ctx,
        {
            "approval": (path + "/approvals/" + plan["approvals"][-1]["id"], {}),
            "calendar": ("/calendar", {"params": {"from": at(-200), "to": at(400)}}),
            "overview": ("/overview", {}),
        },
    )
    require(len(rows["approval"]["snapshot"]["tasks"]) == 2, "Approval snapshot lost its tasks")
    require(bool(rows["calendar"]["items"]), "Committed resources missing from calendar")
    require(rows["overview"]["counts"]["approved"] == 1, "Overview lost the approved plan")


def check_completed(r, path, plan):
    rows = read_parallel(
        r.ctx,
        {
            "report": (path + "/report", {}),
            "balance": ("/stock", {"params": {"warehouse_id": r.resources["warehouses"]["id"]}}),
            "ledger": ("/ledger", {"params": {"plan_id": plan["id"]}}),
            "export": (path + "/export", {"raw": True}),
        },
    )
    report = rows["report"]
    require(
        plan["status"] == "completed"
        and report["totals"]["completed_tasks"] == 2
        and report["actual_cost"] == 35,
        "Restoration report is incorrect",
    )
    balance = rows["balance"]["items"][0]
    require(
        (balance["on_hand"], balance["reserved"]) == (13, 0),
        "Consumption/reserve accounting failed",
    )
    ledger = rows["ledger"]["items"]
    require(
        sum(x["on_hand_delta"] for x in ledger) == -7
        and sum(x["reserved_delta"] for x in ledger) == 0,
        "Stock ledger is inconsistent",
    )
    require("Замена муфты" in rows["export"].decode("utf-8-sig"), "Report export is empty")
