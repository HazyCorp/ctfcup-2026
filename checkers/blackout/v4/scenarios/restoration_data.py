
import fuzz
from copy import copy
from uuid import uuid4

from client import require
from scenarios.workflows import at

ROOT = "/api/restoration"


class Restoration:
    def __init__(self, ctx):
        self.ctx = ctx
        self.owner = ctx.owner
        resources = {
            "crews": {
                "leader_id": ctx.lead_user,
                "skills": ["10 кВ"],
                "headcount": 3,
                "available_from": at(-2000),
                "available_until": at(2000),
                "status": "ready",
            },
            "vehicles": {
                "registration": fuzz.asset_designation(),
                "kind": "transport",
                "capacity": 5,
                "status": "ready",
                "inspection_due": at(2000)[:10],
            },
            "warehouses": {"keeper_id": ctx.user, "active": True},
            "materials": {
                "sku": fuzz.token(4).upper(),
                "unit": "piece",
                "minimum_stock": 2,
                "unit_cost": 5,
                "active": True,
            },
        }

        self.resources = {}
        for kind, body in resources.items():
            row = self.mutate("/" + kind, {"district_id": ctx.district, "name": kind, **body})
            updated = self.mutate(
                "/" + kind + "/" + row["id"],
                {**row, "name": kind + " updated"},
                method="PUT",
            )
            require(
                updated["version"] == row["version"] + 1 and updated["name"] == kind + " updated",
                "Resource update lost its name or version",
            )
            self.resources[kind] = updated

        def check_resource(item):
            kind, updated = item
            with self.owner.fork() as client:
                path = "/" + kind + "/" + updated["id"]
                require(client.get(ROOT + path) == updated, "Resource update was not persisted")
                require(
                    any(r["id"] == updated["id"] for r in client.items(ROOT + "/" + kind)),
                    "Resource missing from list",
                )

        list(ctx.read_pool.map(check_resource, self.resources.items()))

        self.stock("receipt", 20)

    def fork(self):
        clone = copy(self)
        clone.owner = self.owner.fork()
        return clone

    def mutate(self, path, body, *, method="POST", client=None, expected=None):
        if expected is None:
            created = method == "POST" and (
                path.count("/") == 1 or path.endswith(("/tasks", "/comments", "/instantiate"))
            )
            expected = (201,) if created else (200,)
        actor = client or self.owner
        result = actor.request(
            method,
            ROOT + path,
            body={"command_id": str(uuid4()), **body},
            expected=expected,
            params={"view": "compact"},
        )
        if all(200 <= status < 300 for status in expected) and path != "/stock":
            kind = "plans" if path.endswith("/instantiate") else path.split("/")[1]
            actor.persisted(
                ROOT + "/" + kind + "/" + result["id"], result, params={"view": "compact"}
            )
        return result

    def stock(self, action, quantity, **fields):
        return self.mutate(
            "/stock",
            {
                "action": action,
                "quantity": quantity,
                "warehouse_id": self.resources["warehouses"]["id"],
                "material_id": self.resources["materials"]["id"],
                # Must stay stable: the idempotency journal hashes the request
                # body, so a per-call random reference breaks command replay.
                "reference": "Накладная",
                **fields,
            },
        )

    def balance(self):
        return self.owner.items(
            ROOT + "/stock", params={"warehouse_id": self.resources["warehouses"]["id"]}
        )[0]

    def plan(self):
        return self.mutate(
            "/plans",
            {
                "district_id": self.ctx.district,
                "title": fuzz.title(),
                "objective": fuzz.sentence(),
                "coordinator_id": self.ctx.user,
                "starts_at": at(-180),
                "deadline": at(300),
                "budget": 1000,
            },
        )

    def task(self, plan, sequence=1, dependencies=None):
        return self.mutate(
            "/plans/" + plan["id"] + "/tasks",
            {
                "version": plan["version"],
                "title": fuzz.title(),
                "sequence": sequence,
                "duration_minutes": 20,
                "planned_start": at(-160 + sequence * 30),
                "crew_id": self.resources["crews"]["id"],
                "vehicle_id": self.resources["vehicles"]["id"],
                "required_skills": ["10 кВ"],
                "safety_checklist": [fuzz.restriction()],
                "dependencies": dependencies or [],
                "requirements": [
                    {
                        "warehouse_id": self.resources["warehouses"]["id"],
                        "material_id": self.resources["materials"]["id"],
                        "quantity": 4,
                    }
                ],
            },
        )

    def action(self, plan, action, client=None, expected=(200,), **fields):
        return self.mutate(
            "/plans/" + plan["id"] + "/actions",
            {"version": plan["version"], "action": action, **fields},
            client=client,
            expected=expected,
        )

    def task_action(self, plan, index, action, client=None, expected=(200,), **fields):
        task = plan["tasks"][index]
        return self.mutate(
            "/plans/" + plan["id"] + "/tasks/" + task["id"] + "/actions",
            {"version": task["version"], "action": action, **fields},
            client=client or self.ctx.lead,
            expected=expected,
        )
