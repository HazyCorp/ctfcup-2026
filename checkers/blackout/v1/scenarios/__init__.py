
from contextlib import ExitStack
from concurrent.futures import ThreadPoolExecutor
from types import SimpleNamespace

from client import Client, require
from identity import credentials, prepare, register, new_asset
from scenarios import portal, accounts


def run_all(host):
    with ExitStack() as stack:
        owner, senior, lead = [stack.enter_context(Client(host)) for _ in range(3)]
        require(owner.get("/health/live")["status"] == "alive", "Invalid liveness response")
        require(owner.get("/health/ready")["status"] == "ready", "Service is not ready")
        senior_account, lead_account = credentials(), credentials()
        read_pool = stack.enter_context(ThreadPoolExecutor(max_workers=4))
        setup_pool = stack.enter_context(ThreadPoolExecutor(max_workers=6))
        lifecycle = setup_pool.submit(accounts.check_lifecycle, host)
        owner_future = setup_pool.submit(prepare, owner)
        senior_future = setup_pool.submit(register, senior, senior_account)
        lead_future = setup_pool.submit(register, lead, lead_account)
        state = owner_future.result()
        senior_user, lead_user = senior_future.result(), lead_future.result()
        ctx = SimpleNamespace(
            owner=owner,
            senior=senior,
            lead=lead,
            state=state,
            district=state["district_id"],
            user=state["user_id"],
            read_pool=read_pool,
        )

        probe = new_asset(owner, state["district_id"])

        def grant_member(values):
            client, roles, name, account, user = values
            require(not client.items("/api/districts"), "Organization isolation failed")
            client.get("/api/assets/" + probe["id"], expected=(404,))
            with owner.fork() as granting:
                granting.post(
                    "/api/members",
                    {
                        "email": user["email"],
                        "roles": roles,
                        "all_districts": True,
                        "district_ids": [],
                    },
                )
            client.organization = owner.organization
            setattr(ctx, name + "_user", user["id"])
            setattr(ctx, name + "_account", account)

        members = [
            (senior, ["senior_dispatcher", "dispatcher"], "senior", senior_account, senior_user),
            (lead, ["crew_lead"], "lead", lead_account, lead_user),
        ]
        list(setup_pool.map(grant_member, members))

        for actor in (senior, lead):
            actor.csrf = actor.get("/api/auth/csrf")["token"]
            require(isinstance(actor.csrf, str) and bool(actor.csrf), "Invalid CSRF token")

        def run_scenario(scenario):
            with ExitStack() as clients:
                local = SimpleNamespace(**vars(ctx))
                for name in ("owner", "senior", "lead"):
                    setattr(local, name, clients.enter_context(getattr(ctx, name).fork()))
                (scenario.run if hasattr(scenario, "run") else scenario)(local)
                return local

        results = list(setup_pool.map(run_scenario, (portal,)))
        ctx.asset = results[0].asset
        accounts.run(ctx)
        lifecycle.result()
