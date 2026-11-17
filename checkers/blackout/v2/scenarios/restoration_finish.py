"""Independent template and stock checks after plan execution has completed."""

from uuid import uuid4

from client import require
from scenarios.restoration_data import ROOT
from scenarios.workflows import at


def check_template(r, plan):
    ctx = r.ctx
    with r.owner as owner:
        template = r.mutate(
            "/templates", {"plan_id": plan["id"], "name": "Кабель", "description": "Типовой ремонт"}
        )
        require(bool(owner.items(ROOT + "/templates")), "Template list is empty")
        owner.persisted(ROOT + "/templates/" + template["id"], template)
        clone = r.mutate(
            "/templates/" + template["id"] + "/instantiate",
            {
                "title": "Повтор",
                "coordinator_id": ctx.user,
                "starts_at": at(0),
                "deadline": at(1000),
                "budget": 1000,
            },
        )
        require(
            len(clone["tasks"]) == 2
            and all(t["crew_id"] is None for t in clone["tasks"])
            and clone["tasks"][1]["dependencies"] == [clone["tasks"][0]["id"]]
            and clone["tasks"][0]["id"] != plan["tasks"][0]["id"],
            "Template did not recreate the DAG",
        )
        clone = r.action(clone, "cancel", comment="Проверка завершена")
        require(clone["status"] == "cancelled", "Plan cancellation failed")


def check_stock(r):
    ctx = r.ctx
    with r.owner:
        other = r.mutate(
            "/warehouses",
            {"district_id": ctx.district, "name": "Резерв", "keeper_id": ctx.user, "active": True},
        )
        r.stock("transfer", 2, destination_id=other["id"])
        target = r.owner.items(ROOT + "/stock", params={"warehouse_id": other["id"]})
        require(
            len(target) == 1 and target[0]["on_hand"] == 2 and target[0]["reserved"] == 0,
            "Transfer did not credit its destination",
        )
        r.stock("writeoff", 1)
        require(r.balance()["on_hand"] == 10, "Transfer/writeoff balance incorrect")
        command = str(uuid4())
        reply = r.stock("receipt", 1, command_id=command)
        require(r.stock("receipt", 1, command_id=command) == reply, "Stock command replay differs")
        r.mutate(
            "/stock", {"action": "receipt", "command_id": command, "quantity": 2}, expected=(409,)
        )
        require(r.balance()["on_hand"] == 11, "Stock replay applied twice")
