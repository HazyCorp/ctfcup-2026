#!/usr/bin/env python3
"""Checker for the example service, v4 — template for CTF checker developers.

Standard library only (urllib). Protocol of HackerDom/checksystem:
  checker.py info
  checker.py check <host>
  checker.py put   <host> <flag_id> <flag> <vuln>
  checker.py get   <host> <flag_id> <flag> <vuln>

Exit codes: 101 OK, 102 CORRUPT, 103 MUMBLE, 104 DOWN, 110 CHECKER_ERROR.
stdout of a failed check is shown to every team on the scoreboard — never
print flags or secrets there. stdout of `put` becomes the new flag id and must
be a JSON object with a "public_flag_id" field (exposed via /flag_ids to
attackers); the whole object is handed back to `get` as <flag_id>.
"""
import json
import random
import socket
import string
import sys
import urllib.error
import urllib.parse
import urllib.request

OK, CORRUPT, MUMBLE, DOWN, CHECKER_ERROR = 101, 102, 103, 104, 110
PORT = 8080
TIMEOUT = 8


def die(code, public="", private=""):
    if public:
        print(public)
    if private:
        print(private, file=sys.stderr)
    sys.exit(code)


def rnd(n=10):
    return "".join(random.choice(string.ascii_lowercase + string.digits) for _ in range(n))


def req(host, method, path, token=None, body=None):
    """One HTTP request. Returns (status, parsed_json_or_text). Network / protocol
    failures raise so the caller can map them to DOWN/MUMBLE."""
    url = f"http://{host}:{PORT}{path}"
    data = json.dumps(body).encode() if body is not None else None
    r = urllib.request.Request(url, data=data, method=method)
    if token:
        r.add_header("Authorization", "Bearer " + token)
    if data is not None:
        r.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(r, timeout=TIMEOUT) as resp:
            raw = resp.read()
            code = resp.status
    except urllib.error.HTTPError as e:
        raw = e.read()
        code = e.code
    except (urllib.error.URLError, socket.timeout, ConnectionError, OSError) as e:
        die(DOWN, "Service is unreachable", f"{method} {path}: {e}")
    try:
        return code, json.loads(raw)
    except ValueError:
        return code, raw.decode("latin1")


def register(host):
    user, password = "u_" + rnd(), rnd(16)
    code, body = req(host, "POST", "/api/register", body={"username": user, "password": password})
    if code != 200 or not isinstance(body, dict) or "token" not in body:
        die(MUMBLE, "Registration failed", f"register -> {code} {body}")
    return user, password, body["token"]


def login(host, user, password):
    code, body = req(host, "POST", "/api/login", body={"username": user, "password": password})
    if code != 200 or not isinstance(body, dict) or "token" not in body:
        die(MUMBLE, "Login failed", f"login -> {code} {body}")
    return body["token"]


def create_note(host, token, title, flag):
    code, body = req(host, "POST", "/api/notes", token=token, body={"title": title, "body": flag})
    if code != 200 or not isinstance(body, dict) or "id" not in body:
        die(MUMBLE, "Could not create a note", f"create -> {code} {body}")
    return body["id"]


def read_note(host, token, note_id):
    code, body = req(host, "GET", f"/api/notes/{note_id}", token=token)
    return code, body


# -- protocol --------------------------------------------------------------
def info():
    print("vulns: 1")
    print('public_flag_description: Flag id = {"user","note_id"}; the flag is the body of that note')
    return OK


def check(host):
    user, password, token = register(host)
    title = rnd(8)
    canary = "canary_" + rnd(20)
    note_id = create_note(host, token, title, canary)

    # list shows the note
    code, body = req(host, "GET", "/api/notes", token=token)
    if code != 200 or not isinstance(body, list) or not any(n.get("id") == note_id for n in body):
        die(MUMBLE, "Own note is missing from the list", f"list -> {code} {body}")

    # fresh login and read back by id
    token2 = login(host, user, password)
    code, body = read_note(host, token2, note_id)
    if code != 200 or not isinstance(body, dict) or body.get("body") != canary:
        die(MUMBLE, "Own note reads back wrong", f"get -> {code} {body}")

    # v4 feature: a random (unguessable) share link
    code, body = req(host, "POST", f"/api/notes/{note_id}/share", token=token2)
    if code != 200 or not isinstance(body, dict) or not body.get("token"):
        die(MUMBLE, "Sharing a note failed", f"share -> {code} {body}")
    code, shared = req(host, "GET", f"/api/shared/{body['token']}")
    if code != 200 or not isinstance(shared, dict) or shared.get("body") != canary:
        die(MUMBLE, "Shared link reads back wrong", f"shared -> {code} {shared}")

    # v4 feature: the note is exported as a downloadable file in the user's dir
    code, text = req(host, "GET", f"/api/files/{note_id}.txt", token=token2)
    if code != 200 or text != canary:
        die(MUMBLE, "File export reads back wrong", f"files -> {code} {text!r}")
    return OK


def put(host, flag_id, flag, vuln):
    user, password, token = register(host)
    title = rnd(8)
    note_id = create_note(host, token, title, flag)

    # verify immediately so a broken put fails here, not next round
    code, body = read_note(host, token, note_id)
    if code != 200 or not isinstance(body, dict) or body.get("body") != flag:
        die(MUMBLE, "Readback after put failed", f"get -> {code} {body}")

    public = json.dumps({"user": user, "note_id": note_id})
    print(json.dumps({"public_flag_id": public, "user": user, "pass": password, "note_id": note_id}))
    return OK


def get(host, flag_id, flag, vuln):
    try:
        info_obj = json.loads(flag_id)
        user, password, note_id = info_obj["user"], info_obj["pass"], info_obj["note_id"]
    except (ValueError, KeyError, TypeError) as e:
        die(CHECKER_ERROR, "", f"bad flag_id {flag_id!r}: {e}")

    token = login(host, user, password)
    code, body = read_note(host, token, note_id)
    if code == 404:
        die(CORRUPT, "The flag is gone", f"get {note_id} -> 404")
    if code != 200 or not isinstance(body, dict):
        die(MUMBLE, "Cannot read the note back", f"get {note_id} -> {code} {body}")
    if body.get("body") != flag:
        die(CORRUPT, "The flag does not match", f"get {note_id}: body != flag")
    return OK


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else ""
    try:
        if mode == "info":
            return info()
        if mode == "check":
            return check(sys.argv[2])
        if mode == "put":
            return put(sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5])
        if mode == "get":
            return get(sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5])
    except SystemExit:
        raise
    except Exception as e:  # never leak a traceback to the board
        die(CHECKER_ERROR, "", f"checker crashed: {e!r}")
    die(CHECKER_ERROR, "", f"unknown mode {mode!r}")


if __name__ == "__main__":
    sys.exit(main())
