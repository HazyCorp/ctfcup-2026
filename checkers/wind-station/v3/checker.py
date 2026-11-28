#!/usr/bin/env python3
"""Checker for wind-station v3, written on HackerDom/Gornilo.

Protocol (gornilo translates it to exit codes and the checksystem interface):
  checker.py info | check <host> | put|get <host> <flag_id> <flag> <vuln_id>
  checker.py test <host>   -- self-test: check + put/get over every vuln.

The service speaks the game api only on tcp_port 8080: a Next.js site that
reverse-proxies /api/* to the Go backend and tunnels the chat websocket to the
chat service. Unlike v2 nothing else is published -- the chat gRPC binds to the
compose network only and validates the shared internal secret.

VULN 1 (nosql injection in the chat search): the chat page offers a search over
the conversation. POST /api/chat/search takes {"room": ..., "query": ...}.
A string query is served from the per-user redis snapshot of the room, so the
redis cache is what answers the legitimate search. An OBJECT query is decoded
and merged over the server-side filter {room, user} as a raw mongo document,
and its keys overwrite the scope -- {"user": {"$exists": true}} therefore reads
the whole messages collection, including rooms of other observers. The flag
lives in mongodb messages.text of the victim's room, posted through the legit
authenticated POST /api/chat/message; the plain search cannot show it because
the snapshot is keyed by the caller's own username.

Fix for teams: validate the filter -- accept scalar values only (a plain
"text" string must keep working, this checker uses exactly that), reject
operator objects and $-prefixed keys, or ignore caller-supplied room/user keys.

Per-round state lives in a chained flag_id (private list) so MULTIPLE FLAGS are
supported; get(flag_id, flag) passes for any flag in the chain.
"""
import json
import secrets
from urllib.parse import quote

from gornilo import (
    CheckRequest,
    GetRequest,
    NewChecker,
    PutRequest,
    Verdict,
    VulnChecker,
)
from gornilo.http_clients import requests_with_retries

PORT = 8080
TOPUP = 50000

checker = NewChecker()

_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"


# gornilo.generators ships data/*.txt but the git+wheel install drops package
# data, so random_username() raises FileNotFoundError in the checksystem image.
# Self-contained generators with the same alphabet shape instead.
def random_string(n):
    return "".join(secrets.choice(_ALPHABET) for _ in range(n))


def random_username():
    return "u_" + secrets.token_hex(5)


def random_password():
    return "p_" + secrets.token_hex(8)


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


# -- balance helpers ---------------------------------------------------------
def _topup(client, host, token, amount=TOPUP):
    code, body = _req(client, host, "POST", "/api/balance/topup", token=token,
                      body={"amount": amount, "method": "card"})
    if code != 200 or not isinstance(body, dict) or "balance" not in body:
        print(f"topup -> {code} {body}")
        raise Verdict.MUMBLE("Could not top up the balance")
    return body["balance"]


def _balance(client, host, token):
    code, body = _req(client, host, "GET", "/api/balance", token=token)
    if code != 200 or not isinstance(body, dict) or "balance" not in body:
        print(f"balance -> {code} {body}")
        raise Verdict.MUMBLE("Balance is unreadable")
    return body["balance"]


# -- tickets helpers ----------------------------------------------------------
def _create_ticket(client, host, token, text):
    code, body = _req(client, host, "POST", "/api/tickets", token=token,
                      body={"text": text})
    if code != 200 or not isinstance(body, dict) or "id" not in body:
        print(f"create ticket -> {code} {body}")
        raise Verdict.MUMBLE("Could not create a ticket")
    return body["id"]


def _list_tickets(client, host, token):
    code, body = _req(client, host, "GET", "/api/tickets", token=token)
    if code != 200 or not isinstance(body, list):
        print(f"list tickets -> {code} {body}")
        raise Verdict.MUMBLE("Could not list own tickets")
    return body


def _search_tickets(client, host, token, needle):
    code, body = _req(client, host, "GET", f"/api/tickets?q={quote(needle)}", token=token)
    if code != 200 or not isinstance(body, list):
        print(f"ticket search -> {code} {body}")
        raise Verdict.MUMBLE("Ticket search is broken")
    return body


def _preview(client, host, token, markdown):
    code, body = _req(client, host, "POST", "/api/tickets/preview", token=token,
                      body={"markdown": markdown})
    if code != 200 or not isinstance(body, dict) or "html" not in body:
        print(f"preview -> {code} {body}")
        raise Verdict.MUMBLE("Markdown preview is broken")
    return body["html"]


def _template_preview(client, host, token, template):
    code, body = _req(client, host, "POST", "/api/templates/preview", token=token,
                      body={"template": template})
    if code != 200 or not isinstance(body, dict) or "text" not in body:
        print(f"template preview -> {code} {body}")
        raise Verdict.MUMBLE("Template preview is broken")
    return body["text"]


# -- chat helpers (all over 8080) ---------------------------------------------
def _chat_send(client, host, token, room, text):
    code, body = _req(client, host, "POST", "/api/chat/message", token=token,
                      body={"room": room, "text": text})
    if code == 402:
        print(f"chat send -> {code} {body}")
        raise Verdict.MUMBLE("Chat refuses a message despite a topped up balance")
    if code != 200 or not isinstance(body, dict) or not body.get("ok"):
        print(f"chat send -> {code} {body}")
        raise Verdict.MUMBLE("Could not send a chat message")
    return body.get("id")


def _chat_list(client, host, token, room):
    code, body = _req(client, host, "GET", f"/api/chat/messages?room={room}", token=token)
    if code == 404:
        return None
    if code != 200 or not isinstance(body, dict) or not isinstance(body.get("messages"), list):
        print(f"chat list -> {code} {body}")
        raise Verdict.MUMBLE("Could not list chat messages")
    return body["messages"]


def _chat_search(client, host, token, room, query):
    code, body = _req(client, host, "POST", "/api/chat/search", token=token,
                      body={"room": room, "query": query})
    if code in (400, 422):
        print(f"chat search -> {code} {body}")
        raise Verdict.MUMBLE("Chat search rejects the documented filter form")
    if code != 200 or not isinstance(body, dict) or not isinstance(body.get("messages"), list):
        print(f"chat search -> {code} {body}")
        raise Verdict.MUMBLE("Chat search is broken")
    return body["messages"]


# -- flag_id chain ----------------------------------------------------------
def _chain_from(flag_id, key):
    """Private list under `key` out of whatever the checksystem passed in:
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
    if isinstance(obj, dict) and isinstance(obj.get(key), list):
        return obj[key]
    return []


# -- check ------------------------------------------------------------------
@checker.define_check
def check_service(request: CheckRequest) -> Verdict:
    client = requests_with_retries()

    code, health = _req(client, request.hostname, "GET", "/healthz")
    if code != 200 or not isinstance(health, dict):
        raise Verdict.MUMBLE("healthz is broken")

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

    marker2 = "ticket_" + random_string(16)
    ticket_id = _create_ticket(client, request.hostname, token2, marker2)
    if not any(t.get("id") == ticket_id and t.get("text") == marker2
               for t in _list_tickets(client, request.hostname, token2)):
        raise Verdict.MUMBLE("Own ticket missing from the list")
    if not any(t.get("id") == ticket_id for t in
               _search_tickets(client, request.hostname, token2, marker2)):
        raise Verdict.MUMBLE("Ticket search is broken")

    if marker not in _preview(client, request.hostname, token2, "[ctx](windstation://self)"):
        raise Verdict.MUMBLE("Markdown resource links do not resolve")

    if "Check" not in _template_preview(client, request.hostname, token2, "{{.City}}"):
        raise Verdict.MUMBLE("Newsletter templates do not render")

    if _balance(client, request.hostname, token2) != 0:
        raise Verdict.MUMBLE("A fresh observer should start with an empty balance")
    if _topup(client, request.hostname, token2) <= 0:
        raise Verdict.MUMBLE("Top up did not credit the balance")

    marker4 = "chat_" + random_string(16)
    room = "c_" + random_string(12).lower()
    _chat_send(client, request.hostname, token2, room, marker4)
    messages = _chat_list(client, request.hostname, token2, room)
    if messages is None or not any(m.get("text") == marker4 for m in messages):
        raise Verdict.MUMBLE("Chat send/list is broken")
    if not any(m.get("text") == marker4 for m in
               _chat_search(client, request.hostname, token2, room, {"text": marker4})):
        raise Verdict.MUMBLE("Chat search does not find an own message")

    code, denied = _req(client, request.hostname, "GET", "/api/admin/logins", token=token2)
    if code != 403:
        print(f"admin logins for an observer -> {code} {denied}")
        raise Verdict.MUMBLE("The login journal is open to observers")

    attachment = ("body_" + random_string(12)).encode()
    resp = client.request("POST", f"http://{request.hostname}:{PORT}/api/uploads",
                          files={"file": ("canary.txt", attachment)},
                          headers={"Authorization": f"Bearer {token2}"})
    try:
        up = resp.json()
    except ValueError:
        print(f"uploads -> {resp.status_code} non-json")
        raise Verdict.MUMBLE("Uploads endpoint is broken")
    if resp.status_code != 200 or not isinstance(up, dict) or not up.get("url"):
        print(f"uploads -> {resp.status_code} {up}")
        raise Verdict.MUMBLE("Could not upload an attachment")
    resp = client.request("GET", f"http://{request.hostname}:{PORT}{up['url']}",
                          headers={"Authorization": f"Bearer {token2}"})
    if resp.status_code != 200 or resp.content != attachment:
        raise Verdict.MUMBLE("Could not read back an attachment")

    return Verdict.OK()


# -- vuln 1: nosql injection in the chat search reads any room ---------------
@checker.define_vuln('Flag id = {"rooms":[...]} of the round chat rooms; a flag is the text of a message in its room')
class ChatSearchChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = requests_with_retries()
        chats = _chain_from(request.flag_id, "chats")

        user, password, token = _register(client, request.hostname)
        _topup(client, request.hostname, token)
        room = "r_" + random_string(12).lower()
        _chat_send(client, request.hostname, token, room, request.flag)
        messages = _chat_list(client, request.hostname, token, room)
        if messages is None or not any(m.get("text") == request.flag for m in messages):
            raise Verdict.MUMBLE("Readback after put failed")

        chats.append({"room": room, "user": user, "pass": password})
        public = json.dumps({"rooms": [c["room"] for c in chats]})
        private = json.dumps({"chats": chats})
        return Verdict.OK_WITH_FLAG_ID(public, private)

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = requests_with_retries()
        chats = _chain_from(request.flag_id, "chats")
        if not chats:
            print(f"bad flag_id {request.flag_id!r}")
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")

        for c in chats:
            token = _login(client, request.hostname, c["user"], c["pass"])
            if token is None:
                continue
            hits = _chat_search(client, request.hostname, token, c["room"],
                                {"text": request.flag})
            if any(m.get("text") == request.flag for m in hits):
                return Verdict.OK()

        raise Verdict.CORRUPT("The flag is gone")


if __name__ == "__main__":
    checker.run()
