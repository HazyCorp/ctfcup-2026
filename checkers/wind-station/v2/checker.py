#!/usr/bin/env python3
"""Checker for wind-station v2, written on HackerDom/Gornilo.

Protocol (gornilo translates it to exit codes and the checksystem interface):
  checker.py info | check <host> | put|get <host> <flag_id> <flag> <vuln_id>
  checker.py test <host>   -- self-test: check + put/get over every vuln.

The service speaks the game api only on tcp_port 8080 (a Next.js site that
reverse-proxies /api/* to the Go backend, and tunnels the chat websocket to
the chat service). The chat gRPC on 8083 exists for attackers only: every
put/get/check here goes over 8080 like in every other version.

VULN 1 (markdown + custom protocol): POST /api/tickets/preview renders the
ticket markdown server-side; links with the custom windstation:// scheme are
resolved by the backend: windstation://self yields the author's own context,
but windstation://context/<username> yields ANY user's context because the
resolver has no ownership check -- the flag lives in users.context.

VULN 2 (ssti -> rce): POST /api/templates/preview runs the user's newsletter
template through text/template with diagnostic funcs (run/read/env) exposed
to template authors, so {{run "cat ..."}} executes commands in the api
container. The flag is stored as a FILE: POST /api/exports/<name> (raw body)
returns a random receipt, and the only intended read path GET /api/exports
needs name+receipt, so the flag file has no public read endpoint.

VULN 3 (open grpc): the chat service stores rooms/messages in mongodb and
serves them over gRPC on 8083 (cleartext h2c) without validating any
metadata -- auth lives only in the api. Anyone who reaches the port can call
ListRooms/ListMessages -- the flag lives in messages.text of the victim's
room, posted through the legit authenticated POST /api/chat/message.

All three vulns store per-round state in a chained flag_id (private list) so
MULTIPLE FLAGS are supported; get(flag_id, flag) passes for any flag in the chain.
"""
import json
import secrets
from urllib.parse import quote

import requests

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
def _retry_code(exc):
    text = str(exc)
    for code in (400, 404, 500, 502):
        if f"too many {code}" in text:
            return code
    return 500


def _req(client, host, method, path, token=None, body=None):
    headers = {"Authorization": f"Bearer {token}"} if token else {}
    try:
        resp = client.request(method, f"http://{host}:{PORT}{path}", json=body, headers=headers)
    except requests.exceptions.RetryError as exc:
        code = _retry_code(exc)
        if code in (502, 503, 504):
            raise Verdict.DOWN("Gateway to the api is down")
        print(f"{method} {path} -> {code} after retries")
        return code, None
    except requests.exceptions.RequestException as exc:
        print(f"{method} {path} -> {exc!r}")
        raise Verdict.DOWN("Connection to the service was lost")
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


# -- export file helpers (api, port 8080, no auth) ---------------------------
def _upload(client, host, name, content):
    try:
        resp = client.request("POST", f"http://{host}:{PORT}/api/exports/{name}",
                              data=content.encode())
    except requests.exceptions.RetryError as exc:
        print(f"upload -> {_retry_code(exc)} after retries")
        raise Verdict.MUMBLE("Could not upload a file")
    except requests.exceptions.RequestException as exc:
        print(f"upload -> {exc!r}")
        raise Verdict.DOWN("Connection to the service was lost")
    try:
        body = resp.json()
    except ValueError:
        print(f"upload -> {resp.status_code} {resp.text[:200]}")
        raise Verdict.MUMBLE("Upload returned non-json")
    if resp.status_code != 200 or not isinstance(body, dict) or not body.get("receipt"):
        print(f"upload -> {resp.status_code} {body}")
        raise Verdict.MUMBLE("Could not upload a file")
    return body["receipt"]


def _download(client, host, name, receipt):
    try:
        resp = client.request("GET", f"http://{host}:{PORT}/api/exports",
                              params={"name": name, "receipt": receipt})
    except requests.exceptions.RetryError:
        return None
    except requests.exceptions.RequestException as exc:
        print(f"download -> {exc!r}")
        raise Verdict.DOWN("Connection to the service was lost")
    if resp.status_code != 200:
        return None
    return resp.text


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


# -- chat helpers (api over 8080; the grpc on 8083 is attacker-facing) -------
def _chat_send(client, host, token, room, text):
    code, body = _req(client, host, "POST", "/api/chat/message", token=token,
                      body={"room": room, "text": text})
    if code != 200 or not isinstance(body, dict) or not body.get("ok"):
        print(f"chat send -> {code} {body}")
        raise Verdict.MUMBLE("Could not send a chat message")
    return body.get("id")


def _chat_list(client, host, token, room):
    code, body = _req(client, host, "GET", f"/api/chat/messages?room={quote(room)}",
                      token=token)
    if code == 404:
        return None
    if code != 200 or not isinstance(body, dict) or not isinstance(body.get("messages"), list):
        print(f"chat list -> {code} {body}")
        raise Verdict.MUMBLE("Could not list chat messages")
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


def _victims_chain_json(victims):
    return json.dumps({"victims": victims})


def _victims_public_json(victims):
    return json.dumps({"users": [v["user"] for v in victims]})


# -- check ------------------------------------------------------------------
@checker.define_check
def check_service(request: CheckRequest) -> Verdict:
    client = requests_with_retries()

    code, health = _req(client, request.hostname, "GET", "/health")
    if code != 200 or not isinstance(health, dict):
        raise Verdict.MUMBLE("health is broken")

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
    code, hits = _req(client, request.hostname, "GET",
                      f"/api/tickets?q={quote(marker2)}", token=token2)
    if code != 200 or not isinstance(hits, list) or not any(
            t.get("id") == ticket_id for t in hits):
        raise Verdict.MUMBLE("Ticket search is broken")

    if marker not in _preview(client, request.hostname, token2, "[ctx](windstation://self)"):
        raise Verdict.MUMBLE("Markdown resource links do not resolve")

    if "Check" not in _template_preview(client, request.hostname, token2, "{{.City}}"):
        raise Verdict.MUMBLE("Newsletter templates do not render")

    marker3 = "canary_" + random_string(20)
    name = "c_" + random_string(12).lower()
    receipt = _upload(client, request.hostname, name, marker3)
    if _download(client, request.hostname, name, receipt) != marker3:
        raise Verdict.MUMBLE("Export file upload/download is broken")

    marker4 = "chat_" + random_string(16)
    room = "c_" + random_string(12).lower()
    _chat_send(client, request.hostname, token2, room, marker4)
    messages = _chat_list(client, request.hostname, token2, room)
    if messages is None or not any(m.get("text") == marker4 for m in messages):
        raise Verdict.MUMBLE("Chat send/list is broken")

    attachment = ("body_" + random_string(12)).encode()
    try:
        resp = client.request("POST", f"http://{request.hostname}:{PORT}/api/uploads",
                              files={"file": ("canary.txt", attachment)},
                              headers={"Authorization": f"Bearer {token2}"})
    except requests.exceptions.RetryError as exc:
        print(f"uploads -> {_retry_code(exc)} after retries")
        raise Verdict.MUMBLE("Could not upload an attachment")
    except requests.exceptions.RequestException as exc:
        print(f"uploads -> {exc!r}")
        raise Verdict.DOWN("Connection to the service was lost")
    try:
        up = resp.json()
    except ValueError:
        print(f"uploads -> {resp.status_code} non-json")
        raise Verdict.MUMBLE("Uploads endpoint is broken")
    if resp.status_code != 200 or not isinstance(up, dict) or not up.get("url"):
        print(f"uploads -> {resp.status_code} {up}")
        raise Verdict.MUMBLE("Could not upload an attachment")
    try:
        resp = client.request("GET", f"http://{request.hostname}:{PORT}{up['url']}",
                              headers={"Authorization": f"Bearer {token2}"})
    except requests.exceptions.RetryError as exc:
        print(f"uploads readback -> {_retry_code(exc)} after retries")
        raise Verdict.MUMBLE("Could not read back an attachment")
    except requests.exceptions.RequestException as exc:
        print(f"uploads readback -> {exc!r}")
        raise Verdict.DOWN("Connection to the service was lost")
    if resp.status_code != 200 or resp.content != attachment:
        raise Verdict.MUMBLE("Could not read back an attachment")
    return Verdict.OK()


# -- vuln 1: markdown windstation:// resolver reads any context --------------
@checker.define_vuln('Flag id = {"users":[...]} of the round observers; a flag is the context of its observer, readable through a windstation://context link in the ticket preview')
class MarkdownChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = requests_with_retries()
        victims = _chain_from(request.flag_id, "victims")

        user, password, token = _register(client, request.hostname)
        _set_context(client, request.hostname, token, request.flag)
        if _read_context(client, request.hostname, token) != request.flag:
            raise Verdict.MUMBLE("Readback after put failed")

        victims.append({"user": user, "pass": password})
        return Verdict.OK_WITH_FLAG_ID(
            _victims_public_json(victims), _victims_chain_json(victims)
        )

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = requests_with_retries()
        victims = _chain_from(request.flag_id, "victims")
        if not victims:
            print(f"bad flag_id {request.flag_id!r}")
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")

        for v in victims:
            token = _login(client, request.hostname, v["user"], v["pass"])
            if token is None:
                continue
            if _read_context(client, request.hostname, token) == request.flag:
                return Verdict.OK()

        raise Verdict.CORRUPT("The flag is gone")


# -- vuln 2: ssti in the newsletter templates reaches the exports files ------
@checker.define_vuln('Flag id = {"names":[...]} of the round exports; a flag is the content of its file on the api disk')
class TemplateChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = requests_with_retries()
        files = _chain_from(request.flag_id, "files")

        name = "f_" + random_string(12).lower()
        receipt = _upload(client, request.hostname, name, request.flag)
        if _download(client, request.hostname, name, receipt) != request.flag:
            raise Verdict.MUMBLE("Readback after put failed")

        files.append({"name": name, "receipt": receipt})
        public = json.dumps({"names": [f["name"] for f in files]})
        private = json.dumps({"files": files})
        return Verdict.OK_WITH_FLAG_ID(public, private)

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = requests_with_retries()
        files = _chain_from(request.flag_id, "files")
        if not files:
            print(f"bad flag_id {request.flag_id!r}")
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")

        for f in files:
            if _download(client, request.hostname, f["name"], f["receipt"]) == request.flag:
                return Verdict.OK()

        raise Verdict.CORRUPT("The flag is gone")


# -- vuln 3: the chat grpc on 8083 serves everyone ---------------------------
@checker.define_vuln('Flag id = {"rooms":[...]} of the round chat rooms; a flag is the text of a message in its room')
class ChatChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = requests_with_retries()
        chats = _chain_from(request.flag_id, "chats")

        user, password, token = _register(client, request.hostname)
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
            messages = _chat_list(client, request.hostname, token, c["room"])
            if messages and any(m.get("text") == request.flag for m in messages):
                return Verdict.OK()

        raise Verdict.CORRUPT("The flag is gone")


if __name__ == "__main__":
    checker.run()
