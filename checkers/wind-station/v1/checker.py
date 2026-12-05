#!/usr/bin/env python3
"""Checker for wind-station v1, written on HackerDom/Gornilo.

Protocol (gornilo translates it to exit codes and the checksystem interface):
  checker.py info | check <host> | put|get <host> <flag_id> <flag> <vuln_id>
  checker.py test <host>   -- self-test: check + put/get over every vuln.

The service speaks only on tcp_port 8080 (a C landing that reverse-proxies
/api/* to the FastAPI backend), which is the single published port.

VULN 1 (token): the session token is derived from the username by the custom
hash in the service's libwsauth .so, so anyone can recompute it and read the
victim's context -- the flag lives in users.context.

VULN 2 (sqli): GET /api/tickets?q= interpolates q into the SQL string, so an
authenticated attacker can UNION out every row of the tickets table -- the
flag lives in tickets.text. The tickets data is read under a separate
database user that has no grants on users/observations (and the app user has
no grants on tickets), so the two attack surfaces never intersect: a ticket
SQLi cannot reach the contexts and the token trick cannot reach the tickets.

VULN 3 (rce): the flag is stored as a FILE uploaded to the website
(POST /upload/<name> on the C server; the body is the flag). The upload
returns a random receipt and the only intended read path GET /download needs
name+receipt, so the flag has no public read endpoint. The website's
"providers" page GET /providers?feed=<slug> builds
popen("curl -sS -m 4 https://feeds.windstation.test/<slug>.json 2>&1") with
the slug only length/`..`-checked, so a shell metacharacter in feed gives
command execution inside the landing container and
`cat /srv/wind-landing/uploads/<name>` reads the flag file.

All three vulns store per-round state in a chained flag_id (private list) so
MULTIPLE FLAGS are supported; get(flag_id, flag) passes for any flag in the chain.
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


# -- file upload/download helpers (website, port 8080, no auth) ---------------
def _upload(client, host, name, content):
    try:
        resp = client.request("POST", f"http://{host}:{PORT}/upload/{name}",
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
        resp = client.request("GET", f"http://{host}:{PORT}/download",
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


def _observers_chain_json(observers):
    return json.dumps({"observers": observers})


def _observers_public_json(observers):
    return json.dumps({"users": [o["user"] for o in observers]})


# -- check ------------------------------------------------------------------
@checker.define_check
def check_service(request: CheckRequest) -> Verdict:
    client = _random_client()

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

    marker3 = "canary_" + random_string(20)
    name = "c_" + random_string(12).lower()
    receipt = _upload(client, request.hostname, name, marker3)
    if _download(client, request.hostname, name, receipt) != marker3:
        raise Verdict.MUMBLE("File upload/download is broken")
    return Verdict.OK()


# -- vuln 1: predictable session token ---------------------------------------
@checker.define_vuln('Flag id = {"users":[...]} of the round observers; a flag is the context of its observer')
class TokenChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = _random_client()
        observers = _chain_from(request.flag_id, "observers")

        user, password, token = _register(client, request.hostname)
        _set_context(client, request.hostname, token, request.flag)
        if _read_context(client, request.hostname, token) != request.flag:
            raise Verdict.MUMBLE("Readback after put failed")

        observers.append({"user": user, "pass": password})
        return Verdict.OK_WITH_FLAG_ID(
            _observers_public_json(observers), _observers_chain_json(observers)
        )

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = _random_client()
        observers = _chain_from(request.flag_id, "observers")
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


# -- vuln 2: SQL injection in the ticket search -------------------------------
@checker.define_vuln('Flag id = {"ticket_ids":[...]} of the round tickets; a flag is the text of its ticket')
class TicketSqlChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = _random_client()
        tickets = _chain_from(request.flag_id, "tickets")

        user, password, token = _register(client, request.hostname)
        ticket_id = _create_ticket(client, request.hostname, token, request.flag)
        if not any(t.get("id") == ticket_id and t.get("text") == request.flag
                   for t in _list_tickets(client, request.hostname, token)):
            raise Verdict.MUMBLE("Readback after put failed")

        tickets.append({"id": ticket_id, "user": user, "pass": password})
        public = json.dumps({"ticket_ids": [t["id"] for t in tickets]})
        private = json.dumps({"tickets": tickets})
        return Verdict.OK_WITH_FLAG_ID(public, private)

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        client = _random_client()
        tickets = _chain_from(request.flag_id, "tickets")
        if not tickets:
            print(f"bad flag_id {request.flag_id!r}")
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")

        for t in tickets:
            token = _login(client, request.hostname, t["user"], t["pass"])
            if token is None:
                continue
            if any(row.get("id") == t["id"] and row.get("text") == request.flag
                   for row in _list_tickets(client, request.hostname, token)):
                return Verdict.OK()

        raise Verdict.CORRUPT("The flag is gone")


# -- vuln 3: command injection (rce) via the /providers page ------------------
@checker.define_vuln('Flag id = {"names":[...]} of the round uploads; a flag is the content of its file')
class FileRceChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        client = _random_client()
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
        client = _random_client()
        files = _chain_from(request.flag_id, "files")
        if not files:
            print(f"bad flag_id {request.flag_id!r}")
            raise Verdict.CHECKER_ERROR("flag_id is not a wind-station chain")

        for f in files:
            if _download(client, request.hostname, f["name"], f["receipt"]) == request.flag:
                return Verdict.OK()

        raise Verdict.CORRUPT("The flag is gone")


if __name__ == "__main__":
    checker.run()
