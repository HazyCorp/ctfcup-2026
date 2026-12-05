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

VULN 2 (path traversal in the chat attachment download): chat attachments live on the
api disk under WS_ATTACHMENTS_DIR. POST /api/chat/attachments stores a multipart file,
kind=outbox (the default) into <dir>/outbox/<generated name> and kind=archive into
<dir>/archive/<name> with a random receipt line prefixed to the content. The archive
half has no ordinary read endpoint -- GET /api/chat/attachments/receipt?name=&receipt=
is the only intended way back, so an archived flag is unreachable through any public
route. GET /api/chat/attachments?name= is the ordinary download the chat UI uses, and
it joins the caller-supplied name straight into <dir>/outbox/, so ../archive/<name>
walks up one level and reads the archived file. The flag is the content of an archived
attachment and the public flag id carries exactly the names that payload needs.
Fix for teams: reduce the name to its last path element (filepath.Base), or reject
separators and ".." before the join. Checker put/get pass bare generated names to the
receipt endpoint only, so a fixed service still scores.

VULN 3 (missing authorization on GET /api/{user_id}/tickets): besides the caller's own
list (GET /api/tickets), the api serves "the reports of observer <id>" at
/api/<user_id>/tickets. The handler authenticates the request (requireUser) and then
lists tickets for the id taken straight from the path -- it never compares that id with
the caller, so any logged-in observer reads any other observer's reports. The flag is the
text of a victim ticket, planted with the legit POST /api/tickets, and the public flag id
is the list of victim observer ids, which is exactly what the payload needs.
GET /api/observers does check ownership (403 for another observer) -- the same shape done
right sits in the neighbouring handler, so the missing comparison is the whole bug.
Fix for teams: reject a path id that is not the caller's (admins excepted), or drop the
route. Checker put/get read the own list via GET /api/tickets, so a fixed service still
scores; check only reads the caller's OWN id through the new route, which works either way.

Per-round state lives in a chained flag_id (private list) so MULTIPLE FLAGS are
supported; get(flag_id, flag) passes for any flag in the chain.
"""
import json
import random
import secrets
from urllib.parse import quote, urlsplit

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


_ENC_POOL = [
    "gzip, deflate", "gzip,deflate", "deflate, gzip", "gzip", "deflate",
    "identity", "gzip, deflate, identity", "gzip;q=1.0, deflate;q=0.9",
    "deflate;q=1.0, gzip;q=0.8", "identity;q=0.5, gzip;q=1.0",
    "gzip;q=0.8,deflate;q=0.6,identity;q=0.4",
]
_ACCEPT_POOL = [
    "*/*",
    "application/json",
    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "application/json, text/plain, */*",
    "text/html;q=0.9,application/json;q=0.8,*/*;q=0.7",
]
_LANG_POOL = [
    "en-US,en;q=0.9", "en-GB,en;q=0.8", "ru-RU,ru;q=0.9,en;q=0.8",
    "de-DE,de;q=0.9,en;q=0.7", "fr-FR,fr;q=0.9,en;q=0.8",
    "en-US,en;q=0.5", "ru,en;q=0.9", "en;q=0.8,ru;q=0.7",
]
_CACHE_POOL = ["no-cache", "max-age=0", "no-store", "max-age=1", "max-age=3600"]
_REF_PATHS = ["/", "/login", "/cabinet", "/feed", "/?ref=check"]
_JSON_CT = [
    "application/json",
    "application/json; charset=utf-8",
    "application/json;charset=UTF-8",
    "application/json; charset=UTF-8",
]


def _rand_hex(n):
    return "".join(random.choice("0123456789abcdef") for _ in range(n))


def _rand_ua():
    chrome = (f"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
              f"(KHTML, like Gecko) Chrome/{random.randint(110, 132)}.0."
              f"{random.randint(0, 9999)}.{random.randint(0, 200)} Safari/537.36")
    firefox = (f"Mozilla/5.0 (X11; Linux x86_64; rv:{random.randint(100, 136)}.0) "
               f"Gecko/20100101 Firefox/{random.randint(100, 136)}.0")
    edge = (f"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            f"(KHTML, like Gecko) Chrome/{random.randint(110, 132)}.0."
            f"{random.randint(0, 9999)}.{random.randint(0, 200)} Safari/537.36 "
            f"Edg/{random.randint(110, 132)}.0.{random.randint(0, 2000)}."
            f"{random.randint(0, 100)}")
    curl = f"curl/{random.randint(7, 8)}.{random.randint(0, 9)}.{random.randint(0, 9)}"
    return random.choice([chrome, firefox, edge, curl])


def _rand_header_name(name):
    r = random.random()
    if r < 0.25:
        return name.lower()
    if r < 0.5:
        return name.upper()
    return name


def _rand_accept_encoding():
    value = random.choice(_ENC_POOL)
    if random.random() < 0.4:
        value = value.replace(", ", ",")
    if random.random() < 0.3:
        value = value.replace(",", ", ")
    if random.random() < 0.3:
        value = value.upper()
    return value


def _rand_headers(url, json_body=False):
    parts = urlsplit(url)
    base = f"{parts.scheme}://{parts.netloc}"
    h = {}

    def put(name, value):
        h[_rand_header_name(name)] = value

    put("User-Agent", _rand_ua())
    put("Accept", random.choice(_ACCEPT_POOL))
    put("Accept-Language", random.choice(_LANG_POOL))
    put("Accept-Encoding", _rand_accept_encoding())
    put("Connection", random.choice(["keep-alive", "Keep-Alive"]))
    if random.random() < 0.7:
        put("Cache-Control", random.choice(_CACHE_POOL))
    if random.random() < 0.6:
        put("DNT", random.choice(["1", "0"]))
    if random.random() < 0.5:
        put("Upgrade-Insecure-Requests", random.choice(["1", "0"]))
    if random.random() < 0.8:
        put("Referer", base + random.choice(_REF_PATHS))
    if random.random() < 0.4:
        put("Origin", base)
    if random.random() < 0.5:
        put("Sec-Fetch-Site", random.choice(["none", "same-origin", "same-site", "cross-site"]))
        put("Sec-Fetch-Mode", random.choice(["navigate", "cors", "no-cors", "same-origin"]))
        put("Sec-Fetch-Dest", random.choice(["document", "empty", "script", "image"]))
    put("X-Request-Id", _rand_hex(random.choice([16, 24, 32])))
    if json_body:
        put("Content-Type", random.choice(_JSON_CT))
    items = list(h.items())
    random.shuffle(items)
    return dict(items)


def _random_client():
    client = requests_with_retries()
    original = client.request

    def request(method, url, **kwargs):
        user_headers = kwargs.pop("headers", None) or {}
        headers = _rand_headers(url, json_body=kwargs.get("json") is not None)
        for key, value in user_headers.items():
            for existing in list(headers.keys()):
                if existing.lower() == key.lower():
                    headers.pop(existing, None)
            headers[key] = value
        kwargs["headers"] = headers
        return original(method, url, **kwargs)

    client.request = request
    return client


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


def _tickets_of(client, host, token, user_id):
    code, body = _req(client, host, "GET", f"/api/{user_id}/tickets", token=token)
    if code != 200 or not isinstance(body, list):
        print(f"tickets of observer -> {code} {body}")
        raise Verdict.MUMBLE("Could not list the tickets of an observer")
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


# -- chat attachment helpers (api over 8080) ---------------------------------
def _attach_upload(client, host, token, content, kind="outbox"):
    headers = {"Authorization": f"Bearer {token}"}
    try:
        resp = client.request("POST", f"http://{host}:{PORT}/api/chat/attachments",
                              headers=headers, files={"file": ("note.bin", content.encode())},
                              data={"kind": kind})
    except requests.exceptions.RetryError as exc:
        print(f"attach upload -> {_retry_code(exc)} after retries")
        raise Verdict.MUMBLE("Could not upload an attachment")
    except requests.exceptions.RequestException as exc:
        print(f"attach upload -> {exc!r}")
        raise Verdict.DOWN("Connection to the service was lost")
    try:
        body = resp.json()
    except ValueError:
        print(f"attach upload -> {resp.status_code} non-json")
        raise Verdict.MUMBLE("Attachment upload returned non-json")
    if resp.status_code != 200 or not isinstance(body, dict) or not body.get("name"):
        print(f"attach upload -> {resp.status_code} {body}")
        raise Verdict.MUMBLE("Could not upload an attachment")
    return body["name"], body.get("receipt") or ""


def _attach_get(client, host, token, name):
    headers = {"Authorization": f"Bearer {token}"}
    try:
        resp = client.request("GET", f"http://{host}:{PORT}/api/chat/attachments",
                              headers=headers, params={"name": name})
    except requests.exceptions.RetryError:
        return None
    except requests.exceptions.RequestException as exc:
        print(f"attach get -> {exc!r}")
        raise Verdict.DOWN("Connection to the service was lost")
    if resp.status_code != 200:
        return None
    return resp.text


def _attach_receipt(client, host, token, name, receipt):
    headers = {"Authorization": f"Bearer {token}"}
    try:
        resp = client.request("GET", f"http://{host}:{PORT}/api/chat/attachments/receipt",
                              headers=headers, params={"name": name, "receipt": receipt})
    except requests.exceptions.RetryError as exc:
        if _retry_code(exc) == 404:
            return None
        print(f"attach receipt -> {_retry_code(exc)} after retries")
        raise Verdict.MUMBLE("Archive read with a good receipt failed")
    except requests.exceptions.RequestException as exc:
        print(f"attach receipt -> {exc!r}")
        raise Verdict.DOWN("Connection to the service was lost")
    if resp.status_code == 404:
        return None
    if resp.status_code != 200:
        print(f"attach receipt -> {resp.status_code} {resp.text[:120]}")
        raise Verdict.MUMBLE("Archive read with a good receipt failed")
    return resp.text


# -- observer profile helper --------------------------------------------------
def _observer_profile(client, host, token):
    code, body = _req(client, host, "GET", "/api/observers", token=token)
    if code != 200 or not isinstance(body, dict) or "username" not in body:
        print(f"observer profile -> {code} {body}")
        raise Verdict.MUMBLE("Observer profile is broken")
    return body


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
    client = _random_client()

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
    if not any(t.get("id") == ticket_id for t in
               _search_tickets(client, request.hostname, token2, marker2)):
        raise Verdict.MUMBLE("Ticket search is broken")

    if marker not in _preview(client, request.hostname, token2, "[ctx](windstation://self)"):
        raise Verdict.MUMBLE("Markdown resource links do not resolve")

    if "Check" not in _template_preview(client, request.hostname, token2, "{{.City}}"):
        raise Verdict.MUMBLE("Newsletter templates do not render")

    profile = _observer_profile(client, request.hostname, token2)
    if profile.get("username") != user or profile.get("context") != marker:
        print(f"own profile -> {profile}")
        raise Verdict.MUMBLE("Own observer profile does not report the observer")

    own_id = profile.get("id")
    if not isinstance(own_id, int) or own_id < 1:
        raise Verdict.MUMBLE("Observer profile reports no observer id")
    if not any(t.get("id") == ticket_id for t in
               _tickets_of(client, request.hostname, token2, own_id)):
        raise Verdict.MUMBLE("Ticket list by observer id does not report the observer")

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

    marker5 = "attach_" + random_string(16)
    out_name, _ = _attach_upload(client, request.hostname, token2, marker5)
    if _attach_get(client, request.hostname, token2, out_name) != marker5:
        raise Verdict.MUMBLE("Chat attachment outbox roundtrip is broken")

    marker6 = "archive_" + random_string(16)
    arc_name, receipt = _attach_upload(client, request.hostname, token2, marker6, kind="archive")
    if not receipt:
        raise Verdict.MUMBLE("Archive upload returned no receipt")
    if _attach_receipt(client, request.hostname, token2, arc_name, receipt) != marker6:
        raise Verdict.MUMBLE("Archive readback with its own receipt is broken")
    try:
        resp = client.request("GET", f"http://{request.hostname}:{PORT}/api/chat/attachments/receipt",
                              headers={"Authorization": f"Bearer {token2}"},
                              params={"name": arc_name, "receipt": "0" * len(receipt)})
        probe = resp.status_code
    except requests.exceptions.RequestException:
        probe = 404
    if probe == 200:
        raise Verdict.MUMBLE("Archive opens with a wrong receipt")

    code, denied = _req(client, request.hostname, "GET", "/api/admin/logins", token=token2)
    if code != 403:
        print(f"admin logins for an observer -> {code} {denied}")
        raise Verdict.MUMBLE("The login journal is open to observers")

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


# -- vuln 1: nosql injection in the chat search reads any room ---------------
@checker.define_vuln('Flag id = {"rooms":[...]} of the round chat rooms; a flag is the text of a message in its room')
class ChatSearchChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = _random_client()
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
        client = _random_client()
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


# -- vuln 2: path traversal in the chat attachment download ------------------
@checker.define_vuln('Flag id = {"names":[...]} of the round archived attachments; a flag is the content of its file')
class AttachmentChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = _random_client()
        files = _chain_from(request.flag_id, "files")

        _, password, token = _register(client, request.hostname)
        name, receipt = _attach_upload(client, request.hostname, token, request.flag, kind="archive")
        if _attach_receipt(client, request.hostname, token, name, receipt) != request.flag:
            raise Verdict.MUMBLE("Readback after put failed")

        files.append({"name": name, "receipt": receipt})
        public = json.dumps({"names": [f["name"] for f in files]})
        private = json.dumps({"files": files})
        return Verdict.OK_WITH_FLAG_ID(public, private)

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = _random_client()
        files = _chain_from(request.flag_id, "files")
        if not files:
            print(f"bad flag_id {request.flag_id!r}")
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")

        _, _, token = _register(client, request.hostname)
        for f in files:
            if _attach_receipt(client, request.hostname, token, f["name"], f["receipt"]) == request.flag:
                return Verdict.OK()

        raise Verdict.CORRUPT("The flag is gone")


# -- vuln 3: GET /api/{user_id}/tickets is authorized but not checked --------
@checker.define_vuln('Flag id = {"user_ids":[...]} of the round observers; a flag is the text of its observer ticket')
class TicketChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = _random_client()
        entries = _chain_from(request.flag_id, "tickets")

        user, password, token = _register(client, request.hostname)
        ticket_id = _create_ticket(client, request.hostname, token, request.flag)
        listed = _list_tickets(client, request.hostname, token)
        if not any(t.get("id") == ticket_id and t.get("text") == request.flag
                   for t in listed):
            raise Verdict.MUMBLE("Readback after put failed")
        profile = _observer_profile(client, request.hostname, token)
        uid = profile.get("id")
        if not isinstance(uid, int) or uid < 1:
            raise Verdict.MUMBLE("Observer profile reports no observer id")

        entries.append({"id": uid, "ticket": ticket_id, "user": user, "pass": password})
        public = json.dumps({"user_ids": [e["id"] for e in entries]})
        private = json.dumps({"tickets": entries})
        return Verdict.OK_WITH_FLAG_ID(public, private)

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = _random_client()
        entries = _chain_from(request.flag_id, "tickets")
        if not entries:
            print(f"bad flag_id {request.flag_id!r}")
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")

        for e in entries:
            token = _login(client, request.hostname, e["user"], e["pass"])
            if token is None:
                continue
            if any(t.get("text") == request.flag for t in
                   _list_tickets(client, request.hostname, token)):
                return Verdict.OK()

        raise Verdict.CORRUPT("The flag is gone")


if __name__ == "__main__":
    checker.run()
