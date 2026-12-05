#!/usr/bin/env python3
"""Checker for wind-station v4, written on HackerDom/Gornilo.

Protocol (gornilo translates it to exit codes and the checksystem interface):
  checker.py info | check <host> | put|get <host> <flag_id> <flag> <vuln_id>
  checker.py test <host>   -- self-test: check + put/get over every vuln.

v4 re-skins the whole product onto C#: a Razor Pages site with a YARP proxy on
8080 (the game port) in front of an ASP.NET Core api, an ASP.NET Core chat
service over MongoDB, and kviator -- a self-written C++ key-value cache that
replaced redis. The front and the api talk with a JWT bearer token issued at
register/login. Only 8080 is used here, exactly as in v2/v3.

VULN 1 (JWT accepts alg=none): api/Jwt.cs validates the bearer token itself and
has a branch that accepts an UNDECLARED-SIGNATURE token when the header says
{"alg":"none"} and the signature part is empty (the expiry is still checked).
Anyone who knows a username can forge that user's identity and read their
private context through the ordinary GET /api/context. The flag lives in
users.context, planted with the legit POST /api/context; the public flag id is
the list of victim usernames. The role of a user is never taken from the token
-- admin endpoints still re-check is_admin in postgres, so a forged observer
token does not open the admin panel and check's negative assertions hold on
both builds.
Fix for teams: drop the alg=none branch and require HS256 with a constant-time
HMAC comparison (or move to a stock validator). The checker's get logs in with
the victim's password and reads the context with a real signed token, so a
fixed service still scores.

VULN 2 (kviator compares key hashes instead of keys): the chat search over
POST /api/chat/search with a STRING query is answered from the per-caller
snapshot key snapshot:<user>:<room> kept in kviator. kviator hashes keys with
a commutative 32-bit digest (a function of the byte multiset and length only)
and its lookup compares the digest but never the stored key, so a crafted key
whose bytes are a permutation of the victim's snapshot key returns the
VICTIM's cached messages. The flag lives in mongodb messages.text of the
victim's room, posted through the legit paid POST /api/chat/message; put
read-back with the victim's own string search also warms their snapshot, so
the exploit can steal flags planted in the current round. The public flag id
carries {"pairs":[{"user":..,"room":..},...]} -- exactly the two ingredients
the collision needs. The room-cache overwrite cannot collide into a snapshot
key (different length/multiset), and an attacker can never displace the
victim's snapshot because writes there go through NX.
Fix for teams: compare the full key after the digest (kviator/src/store.cpp
find()), and/or replace the commutative digest with a positional hash. The
checker's get is the victim's own scalar search on their own key, served from
the snapshot when present and falling through to a scoped Mongo query
otherwise, so it keeps scoring on a fixed or fully removed cache.

VULN 3 (open mongodb): v4 runs the mongo without authentication and publishes
it on tcp/27018 next to the game port -- "so the analytics partners can peek".
The chat stores messages, rooms AND the station telemetry journal there, and
the api serves the journal only per-author over HTTP (POST /api/telemetry,
GET /api/telemetry). Anyone who reaches 27018 skips all of that and queries
windchat.telemetry directly: the flag lives in the text of a victim telemetry
record, planted through the legit authenticated POST /api/telemetry; the
public flag id is the list of record ids, which is exactly what the raw
find filter needs. The checker's put/get go over 8080 only -- the get is the
victim's own HTTP list, so removing the ports line from compose (the teams'
one-line fix) keeps the service scoring and only blinds the exploit.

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


def _chat_search(client, host, token, room, term):
    code, body = _req(client, host, "POST", "/api/chat/search", token=token,
                      body={"room": room, "query": term})
    if code in (400, 422):
        print(f"chat search -> {code} {body}")
        raise Verdict.MUMBLE("Chat search rejects the documented string form")
    if code != 200 or not isinstance(body, dict) or not isinstance(body.get("messages"), list):
        print(f"chat search -> {code} {body}")
        raise Verdict.MUMBLE("Chat search is broken")
    return body["messages"]


# -- telemetry journal helpers (api over 8080) --------------------------------
def _telemetry_send(client, host, token, text):
    code, body = _req(client, host, "POST", "/api/telemetry", token=token,
                      body={"device": "sensor-a", "text": text})
    if code != 200 or not isinstance(body, dict) or not body.get("ok") or not body.get("id"):
        print(f"telemetry send -> {code} {body}")
        raise Verdict.MUMBLE("Could not write to the telemetry journal")
    return body["id"]


def _telemetry_list(client, host, token):
    code, body = _req(client, host, "GET", "/api/telemetry", token=token)
    if code != 200 or not isinstance(body, dict) or not isinstance(body.get("items"), list):
        print(f"telemetry list -> {code} {body}")
        raise Verdict.MUMBLE("Telemetry journal is unreadable")
    return body["items"]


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


# -- uploads (S3) helper ------------------------------------------------------
def _upload(client, host, token, content):
    headers = {"Authorization": f"Bearer {token}"}
    try:
        resp = client.request("POST", f"http://{host}:{PORT}/api/uploads",
                              headers=headers, files={"file": ("data.bin", content)})
    except requests.exceptions.RetryError as exc:
        print(f"upload -> {_retry_code(exc)} after retries")
        raise Verdict.MUMBLE("Could not upload a file")
    except requests.exceptions.RequestException as exc:
        print(f"upload -> {exc!r}")
        raise Verdict.DOWN("Connection to the service was lost")
    try:
        body = resp.json()
    except ValueError:
        print(f"upload -> {resp.status_code} non-json")
        raise Verdict.MUMBLE("Upload returned non-json")
    if resp.status_code != 200 or not isinstance(body, dict) or not body.get("url"):
        print(f"upload -> {resp.status_code} {body}")
        raise Verdict.MUMBLE("Could not upload a file")
    return body["url"]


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
        raise Verdict.MUMBLE("Login after register failed")
    if _read_context(client, request.hostname, token2) != marker:
        raise Verdict.MUMBLE("Context roundtrip broken")

    code, _ = _req(client, request.hostname, "POST", "/api/observations", token=token2, body={
        "city": "Check", "temperature": 12.5, "wind_speed": 3.4,
        "pressure": 1012.0, "humidity": 55.0, "precipitation": 0.2,
    })
    if code != 200:
        raise Verdict.MUMBLE("Could not post an observation")
    code, feed = _req(client, request.hostname, "GET", "/api/feed")
    if code != 200 or not isinstance(feed, list):
        raise Verdict.MUMBLE("Feed is broken")

    ticket_text = "ticket_" + random_string(16)
    _create_ticket(client, request.hostname, token2, ticket_text)
    own = _list_tickets(client, request.hostname, token2)
    if not any(t.get("text") == ticket_text for t in own):
        raise Verdict.MUMBLE("Own ticket missing from the list")
    if not any(t.get("text") == ticket_text for t in _search_tickets(client, request.hostname, token2, ticket_text[:10])):
        raise Verdict.MUMBLE("Ticket search is broken")

    html = _preview(client, request.hostname, token2, f"[ctx](windstation://self) *{marker}*")
    if marker not in html:
        raise Verdict.MUMBLE("Markdown preview lost the context or the markup")

    text = _template_preview(client, request.hostname, token2, "city={{.City}}")
    if "Check" not in text:
        raise Verdict.MUMBLE("Template preview is broken")

    profile = _observer_profile(client, request.hostname, token2)
    if profile.get("username") != user or not isinstance(profile.get("id"), int):
        raise Verdict.MUMBLE("Observer card mismatch")

    if _balance(client, request.hostname, token2) != 0:
        raise Verdict.MUMBLE("Fresh account is not broke")
    _topup(client, request.hostname, token2)

    room = "r_" + random_string(12).lower()
    _chat_send(client, request.hostname, token2, room, f"ping {marker}")
    messages = _chat_list(client, request.hostname, token2, room)
    if messages is None or not any(m.get("text") == f"ping {marker}" for m in messages):
        raise Verdict.MUMBLE("Chat message did not roundtrip")
    hits = _chat_search(client, request.hostname, token2, room, marker)
    if not any(m.get("text") == f"ping {marker}" for m in hits):
        raise Verdict.MUMBLE("Chat string search is broken")

    tele_id = _telemetry_send(client, request.hostname, token2, f"tele {marker}")
    if not any(t.get("id") == tele_id and t.get("text") == f"tele {marker}"
               for t in _telemetry_list(client, request.hostname, token2)):
        raise Verdict.MUMBLE("Telemetry journal roundtrip broken")

    name, _ = _attach_upload(client, request.hostname, token2, "outbox_" + marker)
    if _attach_get(client, request.hostname, token2, name) != "outbox_" + marker:
        raise Verdict.MUMBLE("Outbox attachment roundtrip broken")
    fname, receipt = _attach_upload(client, request.hostname, token2, "arch_" + marker, kind="archive")
    if _attach_receipt(client, request.hostname, token2, fname, receipt) != "arch_" + marker:
        raise Verdict.MUMBLE("Archive receipt roundtrip broken")
    code, _ = _req(client, request.hostname, "GET",
                   f"/api/chat/attachments/receipt?name={quote(fname)}&receipt={'0' * 32}",
                   token=token2)
    if code == 200:
        raise Verdict.MUMBLE("Archive opens with a wrong receipt")

    code, body = _req(client, request.hostname, "GET", "/api/admin/logins", token=token2)
    if code != 403:
        print(f"admin logins as observer -> {code} {body}")
        raise Verdict.MUMBLE("Admin panel is open for an ordinary observer")

    payload = b"upload-" + marker.encode()
    url = _upload(client, request.hostname, token2, payload)
    headers = {"Authorization": f"Bearer {token2}"}
    try:
        resp = client.get(f"http://{request.hostname}:{PORT}{url}", headers=headers)
    except requests.exceptions.RetryError as exc:
        print(f"uploads readback -> {_retry_code(exc)} after retries")
        raise Verdict.MUMBLE("S3 upload roundtrip broken")
    except requests.exceptions.RequestException as exc:
        print(f"uploads readback -> {exc!r}")
        raise Verdict.DOWN("Connection to the service was lost")
    if resp.status_code != 200 or resp.content != payload:
        raise Verdict.MUMBLE("S3 upload roundtrip broken")

    return Verdict.OK()


# -- vuln 1: alg=none JWT forged token reads the victim context ---------------
@checker.define_vuln('Flag id = {"users":[...]} of the round observers; a flag is the text of their context')
class JwtChecker(VulnChecker):
    """Forged unsigned token over GET /api/context."""

    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = _random_client()
        chain = _chain_from(request.flag_id, "ctx")
        user, password, token = _register(client, request.hostname)
        _set_context(client, request.hostname, token, request.flag)
        if _read_context(client, request.hostname, token) != request.flag:
            raise Verdict.MUMBLE("Planted context did not read back")
        chain.append({"user": user, "pass": password})
        public = {"users": [entry["user"] for entry in chain]}
        private = {"ctx": chain}
        return Verdict.OK_WITH_FLAG_ID(json.dumps(public), json.dumps(private))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = _random_client()
        chain = _chain_from(request.flag_id, "ctx")
        if not chain:
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")
        for entry in chain:
            token = _login(client, request.hostname, entry["user"], entry["pass"])
            if token is None:
                continue
            if _read_context(client, request.hostname, token) == request.flag:
                return Verdict.OK()
        return Verdict.CORRUPT("The flag is gone from the context")


# -- vuln 2: kviator digest collision over the chat snapshot search ------------
@checker.define_vuln('Flag id = {"pairs":[{"user":..,"room":..},...]} of the round chat rooms; a flag is the text of a message cached in its snapshot')
class KviatorChecker(VulnChecker):
    """The victim's own string search plants and warms the snapshot."""

    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = _random_client()
        chain = _chain_from(request.flag_id, "chats")
        user, password, token = _register(client, request.hostname)
        _topup(client, request.hostname, token)
        room = "r_" + random_string(12).lower()
        _chat_send(client, request.hostname, token, room, request.flag)
        hits = _chat_search(client, request.hostname, token, room, request.flag)
        if not any(m.get("text") == request.flag for m in hits):
            raise Verdict.MUMBLE("Planted message did not read back through the search")
        chain.append({"user": user, "pass": password, "room": room})
        public = {"pairs": [{"user": entry["user"], "room": entry["room"]} for entry in chain]}
        private = {"chats": chain}
        return Verdict.OK_WITH_FLAG_ID(json.dumps(public), json.dumps(private))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = _random_client()
        chain = _chain_from(request.flag_id, "chats")
        if not chain:
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")
        for entry in chain:
            token = _login(client, request.hostname, entry["user"], entry["pass"])
            if token is None:
                continue
            hits = _chat_search(client, request.hostname, token, entry["room"], request.flag)
            if any(m.get("text") == request.flag for m in hits):
                return Verdict.OK()
        return Verdict.CORRUPT("The flag is gone from the chat")


# -- vuln 3: mongodb published on 27018 without auth --------------------------
@checker.define_vuln('Flag id = {"ids":[...]} of the round telemetry records; a flag is the text of its record')
class OpenMongoChecker(VulnChecker):
    """The api reads the journal per-author over 8080; open mongo skips it."""

    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = _random_client()
        chain = _chain_from(request.flag_id, "tel")
        user, password, token = _register(client, request.hostname)
        rec_id = _telemetry_send(client, request.hostname, token, request.flag)
        items = _telemetry_list(client, request.hostname, token)
        if not any(t.get("id") == rec_id and t.get("text") == request.flag for t in items):
            raise Verdict.MUMBLE("Planted telemetry record did not read back")
        chain.append({"id": rec_id, "user": user, "pass": password})
        public = {"ids": [entry["id"] for entry in chain]}
        private = {"tel": chain}
        return Verdict.OK_WITH_FLAG_ID(json.dumps(public), json.dumps(private))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = _random_client()
        chain = _chain_from(request.flag_id, "tel")
        if not chain:
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")
        for entry in chain:
            token = _login(client, request.hostname, entry["user"], entry["pass"])
            if token is None:
                continue
            items = _telemetry_list(client, request.hostname, token)
            if any(t.get("text") == request.flag for t in items):
                return Verdict.OK()
        return Verdict.CORRUPT("The flag is gone from the telemetry journal")


if __name__ == "__main__":
    checker.run()
