#!/usr/bin/env python3
"""Checker for wind-station v1, written on HackerDom/Gornilo.

Protocol (gornilo translates it to exit codes and the checksystem interface):
  checker.py info | check <host> | put|get <host> <flag_id> <flag> <vuln_id>
  checker.py test <host>   -- self-test: check + put/get over every vuln.

The service speaks only on tcp_port 8080 (a C landing that reverse-proxies
/api/* to the FastAPI backend), which is the single published port.

The flag is stored in the private context of a freshly registered observer.
MULTIPLE FLAGS per round are supported through gornilo's flag_id chaining:
`put` returns OK_WITH_FLAG_ID(public, private); the checksystem passes that
blob back as `flag_id` into the next `put` of the round and into `get`. The
private part accumulates every observer planted so far, so:
  - put #k of a round plants flag #k and returns a chain over flags 1..k;
  - get(flag_id_k, flag_j) succeeds for any j <= k (the flag is looked up
    by the owner's password over the whole chain);
  - the public part is {"users": [u_1..u_k]} -- all usernames of the round,
    enough for the exploit to steal every planted flag in one pass.
If a checksystem passes a fresh (uncorrelated) flag_id, parsing falls back to
an empty chain and the checker degrades to one flag per put -- still correct.

vuln (v1): the session token is sha256(username), so anyone can impersonate
an observer from their username and read their context.
"""
import json

from gornilo import (
    CheckRequest,
    GetRequest,
    NewChecker,
    PutRequest,
    Verdict,
    VulnChecker,
)
from gornilo.generators import random_password, random_string, random_username
from gornilo.http_clients import requests_with_retries

PORT = 8080

checker = NewChecker()


# -- service api helpers ----------------------------------------------------
def _req(client, host, method, path, token=None, body=None):
    headers = {"Authorization": f"Bearer {token}"} if token else {}
    resp = client.request(method, f"http://{host}:{PORT}{path}", json=body, headers=headers)
    if resp.status_code in (502, 503, 504):
        raise Verdict.DOWN("Gateway to the api is down")
    try:
        return resp.status_code, resp.json()
    except ValueError:
        print(f"{method} {path} -> {resp.status_code} non-json: {resp.text[:200]}")
        raise Verdict.MUMBLE("Service returned non-json")


def _register(client, host):
    user, password = random_username(), random_password()
    code, body = _req(client, host, "POST", "/api/register",
                      body={"username": user, "password": password})
    if code != 200 or not isinstance(body, dict) or not body.get("token"):
        print(f"register -> {code} {body}")
        raise Verdict.MUMBLE("Registration failed")
    return user, password, body["token"]


def _login(client, host, user, password):
    code, body = _req(client, host, "POST", "/api/login",
                      body={"username": user, "password": password})
    if code != 200 or not isinstance(body, dict) or not body.get("token"):
        return None
    return body["token"]


def _set_context(client, host, token, context):
    code, body = _req(client, host, "POST", "/api/context", token=token,
                      body={"context": context})
    if code != 200 or not isinstance(body, dict) or not body.get("ok"):
        print(f"set context -> {code} {body}")
        raise Verdict.MUMBLE("Could not set the context")


def _read_context(client, host, token):
    code, body = _req(client, host, "GET", "/api/context", token=token)
    if code == 401:
        return None
    if code != 200 or not isinstance(body, dict) or "context" not in body:
        print(f"read context -> {code} {body}")
        raise Verdict.MUMBLE("Could not read the context")
    return body["context"]


# -- flag_id chain ----------------------------------------------------------
def _chain_from(flag_id):
    """Private observers list out of whatever the checksystem passed in:
    the raw private blob or the full {public_flag_id, private_content} envelope."""
    try:
        obj = json.loads(flag_id)
    except (TypeError, ValueError):
        return []
    if not isinstance(obj, dict):
        return []
    private = obj.get("private_content")
    if isinstance(private, str):
        try:
            obj = json.loads(private)
        except ValueError:
            return []
    if isinstance(obj, dict) and isinstance(obj.get("observers"), list):
        return obj["observers"]
    return []


def _chain_json(observers):
    return json.dumps({"observers": observers})


def _public_json(observers):
    return json.dumps({"users": [o["user"] for o in observers]})


# -- check ------------------------------------------------------------------
@checker.define_check
def check_service(request: CheckRequest) -> Verdict:
    client = requests_with_retries()

    user, password, token = _register(client, request.hostname)
    marker = "canary_" + random_string(20)
    _set_context(client, request.hostname, token, marker)

    token2 = _login(client, request.hostname, user, password)
    if token2 is None:
        raise Verdict.MUMBLE("Login into the just-registered user failed")
    if _read_context(client, request.hostname, token2) != marker:
        raise Verdict.MUMBLE("Own context reads back wrong")

    code, _ = _req(client, request.hostname, "POST", "/api/observations", token=token2, body={
        "city": "Check", "temperature": 1.0, "wind_speed": 2.0,
        "pressure": 1000.0, "humidity": 50.0, "precipitation": 0.0,
    })
    if code != 200:
        raise Verdict.MUMBLE("Could not create an observation")

    code, feed = _req(client, request.hostname, "GET", "/api/feed")
    if code != 200 or not isinstance(feed, list):
        raise Verdict.MUMBLE("The public feed is broken")
    return Verdict.OK()


# -- vuln 1: predictable session token ---------------------------------------
@checker.define_vuln('Flag id = {"users":[...]} of the round observers; a flag is the context of its observer')
class TokenChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = requests_with_retries()
        observers = _chain_from(request.flag_id)

        user, password, token = _register(client, request.hostname)
        _set_context(client, request.hostname, token, request.flag)
        if _read_context(client, request.hostname, token) != request.flag:
            raise Verdict.MUMBLE("Readback after put failed")

        observers.append({"user": user, "pass": password})
        return Verdict.OK_WITH_FLAG_ID(_public_json(observers), _chain_json(observers))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = requests_with_retries()
        observers = _chain_from(request.flag_id)
        if not observers:
            print(f"bad flag_id {request.flag_id!r}")
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")

        for obs in observers:
            token = _login(client, request.hostname, obs["user"], obs["pass"])
            if token is None:
                continue
            if _read_context(client, request.hostname, token) == request.flag:
                return Verdict.OK()

        raise Verdict.CORRUPT("The flag is gone")


if __name__ == "__main__":
    checker.run()
