#!/usr/bin/env python3
"""example service, version 3.

A tiny notes service for CTF developers to use as a template. Pure Python
standard library: ThreadingHTTPServer + sqlite3. One container, one port.

API (JSON over HTTP, port 8080):
  GET  /health                       -> "ok"
  POST /api/register {username,pass}  -> {"token": ...}      create a user
  POST /api/login    {username,pass}  -> {"token": ...}
  POST /api/notes    {title,body}     -> {"id": ...}         (auth, private note)
  GET  /api/notes                     -> [{"id","title"}]    (auth, own notes)
  GET  /api/notes/<id>                -> {"id",...,"body"}    (auth, own)
  GET  /api/search?q=<text>           -> [{"id","title"}]    (auth, own)
  POST /api/notes/<id>/share          -> {"token": ...}      (auth, own, NEW)
  GET  /api/shared/<token>            -> {"id","title","body"}  (NEW, no auth)

Auth: header  Authorization: Bearer <token>

Changes from v2: the search query is parametrized now (no SQL injection).
NEW feature: share a note by a link token, readable without auth.
VULN (v3): the share token is md5(note_id) -> predictable, so anyone who
knows the note id can read it. v4 uses a random stored token.
"""
import json
import os
import secrets
import sqlite3
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DB_PATH = os.environ.get("EXAMPLE_DB", "/var/example/data/example.db")
PORT = int(os.environ.get("EXAMPLE_PORT", "8080"))
TTL = 60 * 40  # delete users/notes older than 40 minutes (flag life is 15 rounds)

_lock = threading.Lock()


def db():
    conn = sqlite3.connect(DB_PATH, timeout=10)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL")
    return conn


def init_db():
    os.makedirs(os.path.dirname(DB_PATH), exist_ok=True)
    with db() as c:
        c.executescript(
            """
            create table if not exists users(
                id integer primary key autoincrement,
                username text unique not null,
                password text not null,
                created real not null);
            create table if not exists notes(
                id integer primary key autoincrement,
                owner integer not null,
                title text not null,
                body text not null,
                created real not null);
            create table if not exists sessions(
                token text primary key,
                user_id integer not null,
                created real not null);
            """
        )


def cleaner():
    while True:
        time.sleep(60)
        bound = time.time() - TTL
        try:
            with _lock, db() as c:
                c.execute("delete from notes where created < ?", (bound,))
                c.execute("delete from sessions where created < ?", (bound,))
                c.execute("delete from users where created < ?", (bound,))
        except Exception:
            pass


class Handler(BaseHTTPRequestHandler):
    server_version = "example/3"

    def log_message(self, *a):
        pass

    # -- helpers ---------------------------------------------------------
    def _send(self, code, obj):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _read_json(self):
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > 64 * 1024:
            return None
        try:
            return json.loads(self.rfile.read(length))
        except Exception:
            return None

    def _user(self):
        auth = self.headers.get("Authorization", "")
        if not auth.startswith("Bearer "):
            return None
        token = auth[7:].strip()
        with _lock, db() as c:
            row = c.execute(
                "select user_id from sessions where token=?", (token,)
            ).fetchone()
        return row["user_id"] if row else None

    # -- routing ---------------------------------------------------------
    def do_GET(self):
        path = self.path.split("?", 1)[0]
        if path == "/health":
            return self._send(200, {"status": "ok"})
        if path == "/api/notes":
            return self.list_notes()
        if path == "/api/search":
            return self.search()
        if path.startswith("/api/shared/"):
            return self.get_shared(path[len("/api/shared/"):])
        if path.startswith("/api/notes/"):
            return self.get_note(path[len("/api/notes/"):])
        return self._send(404, {"error": "not found"})

    def do_POST(self):
        if self.path == "/api/register":
            return self.register()
        if self.path == "/api/login":
            return self.login()
        if self.path == "/api/notes":
            return self.create_note()
        if self.path.startswith("/api/notes/") and self.path.endswith("/share"):
            return self.share_note(self.path[len("/api/notes/"):-len("/share")])
        return self._send(404, {"error": "not found"})

    # -- handlers --------------------------------------------------------
    def register(self):
        data = self._read_json()
        if not data or not data.get("username") or not data.get("password"):
            return self._send(400, {"error": "username and password required"})
        username = str(data["username"])[:64]
        password = str(data["password"])[:128]
        token = secrets.token_hex(16)
        try:
            with _lock, db() as c:
                cur = c.execute(
                    "insert into users(username,password,created) values(?,?,?)",
                    (username, password, time.time()),
                )
                c.execute(
                    "insert into sessions(token,user_id,created) values(?,?,?)",
                    (token, cur.lastrowid, time.time()),
                )
        except sqlite3.IntegrityError:
            return self._send(409, {"error": "username taken"})
        return self._send(200, {"token": token})

    def login(self):
        data = self._read_json()
        if not data:
            return self._send(400, {"error": "bad request"})
        with _lock, db() as c:
            row = c.execute(
                "select id from users where username=? and password=?",
                (str(data.get("username")), str(data.get("password"))),
            ).fetchone()
            if not row:
                return self._send(401, {"error": "invalid credentials"})
            token = secrets.token_hex(16)
            c.execute(
                "insert into sessions(token,user_id,created) values(?,?,?)",
                (token, row["id"], time.time()),
            )
        return self._send(200, {"token": token})

    def create_note(self):
        uid = self._user()
        if not uid:
            return self._send(401, {"error": "auth required"})
        data = self._read_json()
        if not data or not data.get("body"):
            return self._send(400, {"error": "body required"})
        title = str(data.get("title", ""))[:128]
        body = str(data["body"])[:4096]
        with _lock, db() as c:
            cur = c.execute(
                "insert into notes(owner,title,body,created) values(?,?,?,?)",
                (uid, title, body, time.time()),
            )
            note_id = cur.lastrowid
        return self._send(200, {"id": note_id})

    def list_notes(self):
        uid = self._user()
        if not uid:
            return self._send(401, {"error": "auth required"})
        with _lock, db() as c:
            rows = c.execute(
                "select id,title from notes where owner=? order by id desc", (uid,)
            ).fetchall()
        return self._send(200, [dict(r) for r in rows])

    def get_note(self, raw):
        uid = self._user()
        if not uid:
            return self._send(401, {"error": "auth required"})
        try:
            note_id = int(raw)
        except ValueError:
            return self._send(400, {"error": "bad id"})
        with _lock, db() as c:
            # Fixed since v1: the owner is part of the lookup now (no IDOR).
            row = c.execute(
                "select id,owner,title,body from notes where id=? and owner=?",
                (note_id, uid),
            ).fetchone()
        if not row:
            return self._send(404, {"error": "not found"})
        return self._send(200, dict(row))

    def search(self):
        uid = self._user()
        if not uid:
            return self._send(401, {"error": "auth required"})
        from urllib.parse import parse_qs, urlsplit

        q = parse_qs(urlsplit(self.path).query).get("q", [""])[0]
        # Fixed since v2: the search term is a bound parameter (no SQL injection).
        like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        with _lock, db() as c:
            rows = c.execute(
                "select id,title from notes where owner=? and title like ? escape '\\' "
                "order by id desc",
                (uid, like),
            ).fetchall()
        return self._send(200, [dict(r) for r in rows])

    def share_note(self, raw):
        uid = self._user()
        if not uid:
            return self._send(401, {"error": "auth required"})
        try:
            note_id = int(raw)
        except ValueError:
            return self._send(400, {"error": "bad id"})
        with _lock, db() as c:
            row = c.execute(
                "select id from notes where id=? and owner=?", (note_id, uid)
            ).fetchone()
        if not row:
            return self._send(404, {"error": "not found"})
        # VULN (v3): the token is derived from the note id only -> predictable.
        # Anyone who learns the note id can recompute it. v4 stores a random token.
        import hashlib

        token = hashlib.md5(str(note_id).encode()).hexdigest()
        return self._send(200, {"token": token})

    def get_shared(self, token):
        token = token.strip()
        import hashlib

        with _lock, db() as c:
            rows = c.execute("select id,title,body from notes").fetchall()
        for r in rows:
            if hashlib.md5(str(r["id"]).encode()).hexdigest() == token:
                return self._send(200, dict(r))
        return self._send(404, {"error": "not found"})


def main():
    init_db()
    threading.Thread(target=cleaner, daemon=True).start()
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    print(f"example v3 on :{PORT}", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
