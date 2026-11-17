"""Plans, DAGs, approvals, stock reservations, execution, templates and reports."""

from client import require
from scenarios.restoration_data import ROOT, Restoration
from scenarios.restoration_checks import check_ready, check_approved, check_completed
from scenarios.restoration_finish import check_template, check_stock


def run(ctx):
    r = Restoration(ctx)
    owner = ctx.owner
    plan = r.task(r.plan())
    plan = r.task(plan, 2, [plan["tasks"][0]["id"]])
    path = "/plans/" + plan["id"]
    updated = r.mutate(path, {**plan, "title": "Проверенный план"}, method="PUT")
    require(
        updated["version"] == plan["version"] + 1 and updated["title"] == "Проверенный план",
        "Plan update lost its title or version",
    )
    plan = owner.get(ROOT + path)

    # Editing tasks is versioned by the plan. Cycles must roll back atomically.
    first = plan["tasks"][0]
    task_path = path + "/tasks/" + first["id"]
    plan = r.mutate(
        task_path, {**first, "version": plan["version"], "title": "Замена муфты"}, method="PUT"
    )
    require(plan["tasks"][0]["title"] == "Замена муфты", "Task update lost its title")
    before = plan["version"]
    r.mutate(
        task_path,
        {**plan["tasks"][0], "version": before, "dependencies": [plan["tasks"][1]["id"]]},
        method="PUT",
        expected=(409,),
    )
    require(owner.get(ROOT + path)["version"] == before, "Failed DAG edit changed the plan")
    plan = r.task(plan, 3)
    plan = r.mutate(
        path + "/tasks/" + plan["tasks"][2]["id"], {"version": plan["version"]}, method="DELETE"
    )
    require(len(plan["tasks"]) == 2, "Task deletion failed")
    # A non-empty plan alone is not ready: the budget must cover materials.
    plan = r.mutate(path, {**plan, "budget": 1}, method="PUT")
    analysis = owner.get(ROOT + path + "/analysis")
    require(
        not analysis["ready"] and any(x["code"] == "budget_exceeded" for x in analysis["issues"]),
        "Readiness ignored the material budget",
    )
    r.action(plan, "submit", expected=(409,))
    plan = r.mutate(path, {**plan, "budget": 1000}, method="PUT")
    r.mutate(path + "/comments", {"message": "Материалы на складе"})
    check_ready(ctx, path, plan)

    plan = r.action(plan, "submit")
    r.action(plan, "approve", expected=(403,))
    plan = r.action(plan, "reject", client=ctx.senior, comment="Уточнить")
    plan = r.action(plan, "submit")
    plan = r.action(plan, "approve", client=ctx.senior)
    require(r.balance()["reserved"] == 8, "Approval did not reserve materials")
    plan = r.action(plan, "reopen", comment="Повторная проверка")
    require(r.balance()["reserved"] == 0, "Reopen did not release materials")
    plan = r.action(plan, "submit")
    plan = r.action(plan, "approve", client=ctx.senior)
    check_approved(ctx, path, plan)
    r.mutate(
        "/materials/" + r.resources["materials"]["id"],
        {**r.resources["materials"], "active": False},
        method="PUT",
        expected=(409,),
    )
    for kind, change in (
        ("crews", {"status": "unavailable"}),
        ("vehicles", {"status": "maintenance"}),
        ("warehouses", {"active": False}),
    ):
        resource = r.resources[kind]
        r.mutate(
            "/" + kind + "/" + resource["id"], {**resource, **change}, method="PUT", expected=(409,)
        )
        owner.persisted(ROOT + "/" + kind + "/" + resource["id"], resource)
    plan = r.action(plan, "start")
    r.task_action(
        plan, 1, "start", safety_confirmed=plan["tasks"][1]["safety_checklist"], expected=(409,)
    )
    r.task_action(plan, 0, "start", safety_confirmed=[], expected=(409,))

    for index, qty in enumerate((3, 4)):
        plan = r.task_action(
            plan, index, "start", safety_confirmed=plan["tasks"][index]["safety_checklist"]
        )
        if index == 0:
            plan = r.task_action(plan, index, "progress", progress=40, comment="Раскопано")
            r.task_action(plan, index, "progress", progress=20, comment="Назад", expected=(409,))
            plan = r.task_action(plan, index, "block", comment="Проход закрыт")
            plan = r.task_action(plan, index, "resume", comment="Проход открыт")
        consumption = [
            {"requirement_id": row["id"], "quantity": qty}
            for row in plan["tasks"][index]["requirements"]
        ]
        plan = r.task_action(
            plan, index, "report", comment="Испытания пройдены", consumption=consumption
        )
        if index == 0:
            plan = r.task_action(plan, index, "reject_report", client=owner, comment="Дополнить")
            plan = r.task_action(
                plan, index, "report", comment="Дополнено", consumption=consumption
            )
        r.task_action(plan, index, "accept", expected=(403,))
        plan = r.task_action(plan, index, "accept", client=owner, comment="Принято")

    plan = r.action(plan, "complete", comment="Питание восстановлено")
    check_completed(r, path, plan)

    # Neither branch uses the crew-lead session again. Keep their own clients
    # alive while the caller checks revoked district access and final lists.
    ctx.plan = plan
    ctx.restoration_done = [
        ctx.read_pool.submit(check_template, r.fork(), plan),
        ctx.read_pool.submit(check_stock, r.fork()),
    ]
