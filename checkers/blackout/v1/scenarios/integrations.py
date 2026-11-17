"""OAuth PKCE/RS256, machine scopes, telemetry ordering, history and revocation."""

import base64
import hashlib
import json
import secrets
import time
from urllib.parse import parse_qs, urlsplit
from uuid import uuid4

from client import Client, require
from identity import new_asset
from scenarios.workflows import at


def decode(value):
    return base64.b64decode(value + "=" * (-len(value) % 4), altchars=b"-_", validate=True)


def verify_id_token(token, keys):
    """Verify RSASSA-PKCS1-v1_5 SHA-256 by comparing the entire encoded message."""
    parts = token.split(".")
    require(len(parts) == 3, "Malformed ID token")
    header = json.loads(decode(parts[0]))
    require(header["alg"] == "RS256", "Unexpected ID token algorithm")
    key = next((k for k in keys if k["kid"] == header["kid"]), None)
    require(key is not None and key["kty"] == "RSA", "Signing key missing")
    n, e = int.from_bytes(decode(key["n"]), "big"), int.from_bytes(decode(key["e"]), "big")
    require(2048 <= n.bit_length() <= 8192 and 3 <= e <= 2**32 and e % 2 == 1, "Invalid RSA key")
    size = (n.bit_length() + 7) // 8
    sig = decode(parts[2])
    require(len(sig) == size and int.from_bytes(sig, "big") < n, "Invalid RSA signature")
    digest = hashlib.sha256(".".join(parts[:2]).encode()).digest()
    digest_info = bytes.fromhex("3031300d060960864801650304020105000420") + digest
    expected = b"\x00\x01" + b"\xff" * (size - len(digest_info) - 3) + b"\x00" + digest_info
    actual = pow(int.from_bytes(sig, "big"), e, n).to_bytes(size, "big")
    require(actual == expected, "ID token signature verification failed")
    return json.loads(decode(parts[1]))


def oidc(ctx):
    # Logout must not invalidate the session shared by other CHECK scenarios.
    with Client(ctx.owner.base) as owner:
        owner.post(
            "/api/auth/login", {"email": ctx.state["email"], "password": ctx.state["password"]}
        )
        owner.organization = ctx.owner.organization
        discovery = owner.get("/.well-known/openid-configuration")
        oauth = owner.get("/.well-known/oauth-authorization-server")
        require("S256" in discovery["code_challenge_methods_supported"], "PKCE discovery missing")
        require(
            all(
                oauth[k] == discovery[k]
                for k in ("issuer", "authorization_endpoint", "token_endpoint", "jwks_uri")
            ),
            "OAuth discovery differs",
        )
        redirect = "http://localhost:8090/callback"
        client = owner.post(
            "/api/oidc/clients",
            {
                "name": "PKCE",
                "type": "public",
                "scopes": ["openid", "profile"],
                "redirect_uris": [redirect],
            },
        )
        nonce = secrets.token_hex(16)

        def authorize(client_id, target, method="GET"):
            verifier = secrets.token_urlsafe(48)
            challenge = (
                base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest())
                .decode()
                .rstrip("=")
            )
            params = {
                "client_id": client_id,
                "redirect_uri": target,
                "response_type": "code",
                "scope": "openid profile",
                "code_challenge": challenge,
                "code_challenge_method": "S256",
                "state": "a b&c",
                "nonce": nonce,
            }
            _, headers = owner.request(
                method,
                "/oauth2/authorize",
                expected=(302,),
                raw=True,
                with_headers=True,
                csrf=False,
                **({"params": params} if method == "GET" else {"data": params}),
            )
            location = urlsplit(headers["Location"])
            require(
                location.scheme + "://" + location.netloc + location.path == target,
                "OAuth redirect changed",
            )
            query = parse_qs(location.query)
            require(query["state"] == ["a b&c"], "OAuth state changed")
            return {
                "grant_type": "authorization_code",
                "client_id": client_id,
                "code": query["code"][0],
                "redirect_uri": target,
                "code_verifier": verifier,
            }

        wrong = authorize(client["client_id"], redirect)
        owner.request(
            "POST", "/oauth2/token", data={**wrong, "code_verifier": "Z" * 64}, expected=(400,)
        )
        # Spring invalidates a code after a bad verifier: use an independent grant.
        body = authorize(client["client_id"], redirect, method="POST")
        token = owner.request("POST", "/oauth2/token", data=body)
        claims = verify_id_token(token["id_token"], owner.get("/oauth2/jwks")["keys"])
        audience = claims["aud"] if isinstance(claims["aud"], list) else [claims["aud"]]
        require(
            claims["nonce"] == nonce
            and client["client_id"] in audience
            and claims["sub"] == ctx.user
            and claims["iss"] == discovery["issuer"]
            and claims["exp"] > time.time()
            and claims["iat"] <= time.time() + 60,
            "ID token claims mismatch",
        )
        bearer = {"Authorization": "Bearer " + token["access_token"]}
        for method in ("GET", "POST"):
            require(
                owner.request(method, "/userinfo", headers=bearer, csrf=False)["sub"] == ctx.user,
                "Userinfo subject mismatch",
            )
        owner.get(
            "/api/integration/assets",
            headers={"Authorization": "Bearer " + token["id_token"]},
            expected=(401,),
        )
        owner.request("POST", "/oauth2/token", data=body, expected=(400,))
        # The bootstrap client registers a post-logout redirect; custom clients do not.
        for method in ("GET", "POST"):
            body = authorize("portal-test", discovery["issuer"] + "/oidc/callback")
            logout_token = owner.request("POST", "/oauth2/token", data=body)
            parameters = {
                "id_token_hint": logout_token["id_token"],
                "post_logout_redirect_uri": discovery["issuer"],
                "state": "logout-check",
            }
            _, headers = owner.request(
                method,
                "/connect/logout",
                csrf=False,
                raw=True,
                with_headers=True,
                expected=(302,),
                **({"params": parameters} if method == "GET" else {"data": parameters}),
            )
            require(
                parse_qs(urlsplit(headers["Location"]).query)["state"] == ["logout-check"],
                "OIDC logout lost its state",
            )
            owner.get("/api/me", expected=(401,))
            owner.post(
                "/api/auth/login", {"email": ctx.state["email"], "password": ctx.state["password"]}
            )


def telemetry(ctx):
    owner = ctx.owner
    asset = new_asset(owner, ctx.district)
    source = "source_" + secrets.token_hex(6)
    owner.post("/api/telemetry/sources", {"district_id": ctx.district, "source_id": source})
    require(
        any(row["source_id"] == source for row in owner.items("/api/telemetry/sources")),
        "Telemetry source missing",
    )
    client = owner.post(
        "/api/oidc/clients",
        {
            "name": "Integration",
            "type": "machine",
            "scopes": ["assets:read", "telemetry:write"],
            "redirect_uris": [],
        },
    )
    require(
        any(row["id"] == client["id"] for row in owner.items("/api/oidc/clients")),
        "OAuth client missing",
    )
    token = owner.request(
        "POST",
        "/oauth2/token",
        data={"grant_type": "client_credentials", "scope": "assets:read telemetry:write"},
        auth=(client["client_id"], client["client_secret"]),
    )["access_token"]
    headers = {"Authorization": "Bearer " + token}
    require(
        any(
            row["id"] == asset["id"]
            for row in owner.items("/api/integration/assets", headers=headers)
        ),
        "Integration asset list incomplete",
    )
    body = {
        "event_id": str(uuid4()),
        "district_id": ctx.district,
        "source_id": source,
        "asset_id": asset["id"],
        "epoch": 1,
        "sequence": 2,
        "measured_at": at(0),
        "value": 10,
        "unit": "kV",
        "quality": "good",
    }
    owner.post("/api/integration/telemetry", body, headers=headers)
    owner.post("/api/integration/telemetry", body, headers=headers)
    owner.post(
        "/api/integration/telemetry", {**body, "value": 20}, headers=headers, expected=(409,)
    )
    owner.post(
        "/api/integration/telemetry",
        {**body, "event_id": str(uuid4()), "sequence": 1, "value": 8},
        headers=headers,
    )
    params = {"resolution": "raw", "from": at(-1), "to": at(1)}
    path = "/api/assets/" + asset["id"] + "/measurements"
    deadline = time.monotonic() + 12
    while True:
        history = owner.items(path, params=params)
        # History and the current projection live in different databases. History
        # commits first; seeing it does not imply that projection has committed.
        current = next(
            (row for row in owner.items("/api/telemetry") if row["asset_id"] == asset["id"]), None
        )
        if len(history) == 2 and current is not None:
            break
        require(time.monotonic() < deadline, "Telemetry history did not settle")
        time.sleep(0.025)
    require(
        current is not None and current["sequence"] == 2 and current["value"] == 10,
        "Out-of-order event replaced latest telemetry",
    )
    automatic = owner.get(path, params={**params, "resolution": "auto"})
    require(
        automatic["resolution"] == "raw" and len(automatic["items"]) == 2,
        "Automatic telemetry resolution failed",
    )
    for resolution in ("minute", "hour"):
        aggregate = owner.items(path, params={**params, "resolution": resolution})
        require(
            sum(row["sample_count"] for row in aggregate) == 2
            and sum(row["sample_count"] * row["value"] for row in aggregate) == 18,
            "Telemetry aggregate/deduplication failed",
        )
    basic = (client["client_id"], client["client_secret"])
    require(
        owner.request("POST", "/oauth2/introspect", data={"token": token}, auth=basic)["active"],
        "Introspection lost a valid token",
    )
    owner.request("POST", "/oauth2/revoke", data={"token": token}, auth=basic, raw=True)
    owner.get("/api/integration/assets", headers=headers, expected=(401,))
    require(
        not owner.request("POST", "/oauth2/introspect", data={"token": token}, auth=basic)[
            "active"
        ],
        "Introspection accepted a revoked token",
    )
    token = owner.request(
        "POST",
        "/oauth2/token",
        data={"grant_type": "client_credentials", "scope": "assets:read telemetry:write"},
        auth=basic,
    )["access_token"]
    headers = {"Authorization": "Bearer " + token}
    # No managed client enables the device-code grant advertised by Spring.
    owner.request(
        "POST",
        "/oauth2/device_authorization",
        data={"scope": "assets:read"},
        auth=basic,
        csrf=False,
        expected=(400,),
    )
    owner.request("DELETE", "/api/oidc/clients/" + client["id"])
    owner.get("/api/integration/assets", headers=headers, expected=(401,))


def run(ctx):
    oidc(ctx)
    telemetry(ctx)
