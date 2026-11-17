"""Authorization boundaries and the complete password/session lifecycle."""

import secrets

from client import Client, require
from identity import prepare, new_asset


def run(ctx):
    owner, lead = ctx.owner, ctx.lead
    require(owner.get("/api/me")["user"]["id"] == ctx.user, "Profile identity mismatch")
    require(len(owner.items("/api/members")) == 3, "Membership list mismatch")
    owner.put(
        "/api/members/" + ctx.user,
        {"roles": ["engineer"], "all_districts": True, "district_ids": []},
        expected=(409,),
    )
    lead.post("/api/districts", {"name": "Forbidden"}, expected=(403,))
    other = owner.post("/api/districts", {"name": "Закрытый район"})
    owner.put(
        "/api/members/" + ctx.lead_user,
        {
            "roles": ["crew_lead"],
            "all_districts": False,
            "district_ids": [other["id"]],
            "enabled": True,
        },
    )
    lead.get("/api/assets/" + ctx.asset["id"], expected=(404,))
    lead.get("/api/restoration/plans/" + ctx.plan["id"], expected=(404,))
    require(lead.items("/api/restoration/plans") == [], "District scope leaked plans")
    require(lead.items("/api/restoration/stock") == [], "District scope leaked stock")

    membership = {
        "roles": ["crew_lead"],
        "all_districts": False,
        "district_ids": [other["id"]],
        "enabled": False,
    }
    owner.put("/api/members/" + ctx.lead_user, membership)
    lead.get("/api/assets", expected=(403,))
    owner.put("/api/members/" + ctx.lead_user, {**membership, "enabled": True})
    require(
        any(row["id"] == other["id"] for row in lead.items("/api/districts")),
        "Re-enabled membership did not restore its district",
    )


def check_lifecycle(host):
    # Credential rotation revokes sessions. Give it its own organization so it
    # can run concurrently without invalidating the domain scenarios' sessions.
    with Client(host) as owner:
        state = prepare(owner)
        asset = new_asset(owner, state["district_id"], secrets.token_hex(16))
        existing_sessions = {row["id"] for row in owner.items("/api/sessions")}

        with Client(owner.base) as guest:
            guest.get("/api/me", expected=(401,))
            guest.request(
                "POST",
                "/api/auth/login",
                body={"email": state["email"], "password": state["password"]},
                csrf=False,
                expected=(403,),
            )
            guest.post(
                "/api/auth/login",
                {"email": state["email"], "password": state["password"]},
                headers={"Origin": "https://invalid.example"},
                expected=(403,),
            )
            guest.get("/internal/metrics", expected=(401,))
            guest.post("/api/auth/login", {"email": state["email"], "password": state["password"]})
            guest.organization = owner.organization
            added_sessions = {row["id"] for row in guest.items("/api/sessions")} - existing_sessions
            require(len(added_sessions) == 1, "Login did not create one session")
            old_session = added_sessions.pop()
            owner.request("DELETE", "/api/sessions/" + old_session)
            guest.get("/api/me", expected=(401,))

            new_password = secrets.token_urlsafe(30)
            owner.post(
                "/api/auth/password",
                {"current_password": state["password"], "new_password": new_password},
            )
            owner.post("/api/auth/logout", {})
            owner.get("/api/me", expected=(401,))
            owner.post(
                "/api/auth/login",
                {"email": state["email"], "password": state["password"]},
                expected=(401,),
            )
            owner.post("/api/auth/login", {"email": state["email"], "password": new_password})
            reset = owner.post("/api/members/" + state["user_id"] + "/reset", {})
            owner.post(
                "/api/auth/reset", {"code": reset["code"], "new_password": state["password"]}
            )
            guest.post("/api/auth/login", {"email": state["email"], "password": state["password"]})
            guest.post(
                "/api/auth/reset",
                {"code": reset["code"], "new_password": new_password},
                expected=(400,),
            )
            require(
                guest.get("/api/assets/" + asset["id"])["restrictions"] == asset["restrictions"],
                "Documents changed after password reset",
            )
