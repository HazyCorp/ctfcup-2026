"""OAuth PKCE/RS256, machine scopes, telemetry ordering, history and revocation."""

import base64
import hashlib
import json
import secrets
import time
from urllib.parse import parse_qs, urlsplit
from uuid import uuid4

from client import require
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
    owner = ctx.owner
    discovery = owner.get("/.well-known/openid-configuration")
    require("S256" in discovery["code_challenge_methods_supported"], "PKCE discovery missing")
    require(
        owner.get("/.well-known/oauth-authorization-server") == discovery, "OAuth discovery differs"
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
    verifier = secrets.token_urlsafe(48)
    challenge = (
        base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
    )
    nonce = secrets.token_hex(16)
    _, headers = owner.get(
        "/oauth2/authorize",
        expected=(302,),
        raw=True,
        with_headers=True,
        params={
            "client_id": client["client_id"],
            "redirect_uri": redirect,
            "response_type": "code",
            "scope": "openid profile",
            "code_challenge": challenge,
            "code_challenge_method": "S256",
            "state": "a b&c",
            "nonce": nonce,
        },
    )
    target = urlsplit(headers["Location"])
    require(
        target.scheme + "://" + target.netloc + target.path == redirect, "OAuth redirect changed"
    )
    query = parse_qs(target.query)
    require(query["state"] == ["a b&c"], "OAuth state changed")
    body = {
        "grant_type": "authorization_code",
        "client_id": client["client_id"],
        "code": query["code"][0],
        "redirect_uri": redirect,
        "code_verifier": verifier,
    }
    owner.request(
        "POST", "/oauth2/token", data={**body, "code_verifier": "Z" * 64}, expected=(400,)
    )
    token = owner.request("POST", "/oauth2/token", data=body)
    owner.request("POST", "/oauth2/token", data=body, expected=(400,))
    claims = verify_id_token(token["id_token"], owner.get("/oauth2/jwks")["keys"])
    require(
        claims["nonce"] == nonce
        and claims["aud"] == client["client_id"]
        and claims["sub"] == ctx.user
        and claims["iss"] == discovery["issuer"]
        and claims["exp"] > time.time()
        and claims["iat"] <= time.time() + 60,
        "ID token claims mismatch",
    )
    bearer = {"Authorization": "Bearer " + token["access_token"]}
    require(owner.get("/userinfo", headers=bearer)["sub"] == ctx.user, "Userinfo subject mismatch")
    owner.get("/api/integration/assets", headers=bearer, expected=(401,))
    owner.request(
        "POST",
        "/oauth2/revoke",
        data={"token": token["access_token"], "client_id": client["client_id"]},
    )
    owner.get("/userinfo", headers=bearer, expected=(401,))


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
        data={"grant_type": "client_credentials"},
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
        if len(history) == 2:
            break
        require(time.monotonic() < deadline, "Telemetry history did not settle")
        time.sleep(0.025)
    current = next(
        (row for row in owner.items("/api/telemetry") if row["asset_id"] == asset["id"]), None
    )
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
    owner.request("DELETE", "/api/oidc/clients/" + client["id"])
    owner.get("/api/integration/assets", headers=headers, expected=(401,))


def run(ctx):
    oidc(ctx)
    telemetry(ctx)
