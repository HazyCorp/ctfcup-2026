"""Unchanging put/get logic for the three flags.

The HTTP contract for playlists, comments and profiles is identical
across all versions, so this module never needs to change per round --
only checker/checks/v{1..4}.py (the functionality probe) does.
"""
import json
import random
import string
from urllib.parse import urlsplit

import requests
from requests.adapters import HTTPAdapter
from urllib3.util.retry import Retry

TIMEOUT = 20


class SessionLost(AssertionError):
    """A request on an authenticated session was rejected with 401.

    Raised only when a genuinely authenticated request (after a successful
    login) gets 401, i.e. the session disappeared between login and use. It
    subclasses AssertionError so check_service maps it to MUMBLE without any
    broad exception handler.
    """


def _authed(r, what):
    """raise_for_status for requests that must be authenticated.

    A 401 here means the session vanished, not that the caller forgot to log
    in; that is a service fault (MUMBLE), not a checker bug.
    """
    if r.status_code == 401:
        raise SessionLost(
            f"{what}: 401 on authenticated request "
            f"(session invalidated after a successful login)")
    r.raise_for_status()
    return r


_WORDS = [
    "radio", "signal", "wave", "fm", "am", "dj", "mix", "track", "antenna",
    "tune", "noise", "studio", "broadcast", "tape", "vinyl", "frequency",
    "amplitude", "modulation", "receiver", "transmitter", "playlist",
    "comment", "profile", "listener", "station", "channel", "stereo", "mono",
    "podcast", "jingle", "airwave", "decibel", "hertz", "bandwidth",
]


def _rand_text(min_len=3, max_len=40):
    """Random, plausible-looking human text of random length."""
    min_len = max(1, int(min_len))
    target = random.randint(min_len, max(min_len, int(max_len)))
    words = []
    while len(" ".join(words)) < target:
        words.append(random.choice(_WORDS))
    out = " ".join(words)[:target].strip()
    return out or random.choice(_WORDS)


def _rand_hex(n):
    return "".join(random.choice("0123456789abcdef") for _ in range(n))


def _rand_user():
    # keep <= 32 bytes: handle_register rejects longer usernames, and RPC
    # structs use fixed-size username fields.
    n = random.randint(8, 24)
    suffix = "".join(random.choices(string.ascii_lowercase + string.digits + "_-", k=n))
    pw = "".join(random.choices(string.ascii_letters + string.digits,
                                k=random.randint(8, 32)))
    return f"u_{suffix}", pw


_ENC_COMMON = [
    "gzip, deflate", "gzip,deflate", "deflate, gzip", "gzip", "deflate",
    "identity", "gzip, deflate, identity", "gzip;q=1.0, deflate;q=0.9",
    "deflate;q=1.0, gzip;q=0.8", "identity;q=0.5, gzip;q=1.0",
    "GZIP, DEFLATE", "gzip , deflate",
    "gzip;q=0.8,deflate;q=0.6,identity;q=0.4",
]
_ENC_IDENTITY = [
    "identity", "identity;q=1", "identity;q=1.0", "identity, *;q=0",
    "identity;q=1, gzip;q=0", "identity;q=0.9, *;q=0",
]


def _rand_accept_encoding(identity=False):
    value = random.choice(_ENC_IDENTITY if identity else _ENC_COMMON)
    if random.random() < 0.4:
        value = value.replace(", ", ",")
    if random.random() < 0.3:
        value = value.replace(",", ", ")
    if random.random() < 0.3:
        value = value.upper()
    return value


_ACCEPT_POOL = [
    "*/*",
    "application/json",
    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,"
    "image/webp,*/*;q=0.8",
    "application/json, text/plain, */*",
    "text/html;q=0.9,application/json;q=0.8,*/*;q=0.7",
]
_LANG_POOL = [
    "en-US,en;q=0.9", "en-GB,en;q=0.8", "ru-RU,ru;q=0.9,en;q=0.8",
    "de-DE,de;q=0.9,en;q=0.7", "fr-FR,fr;q=0.9,en;q=0.8",
    "en-US,en;q=0.5", "ru,en;q=0.9", "en;q=0.8,ru;q=0.7",
]
_CACHE_POOL = ["no-cache", "max-age=0", "no-store", "max-age=1", "max-age=3600"]
_REF_PATHS = ["/", "/?ref=feed", "/index.html", "/?utm_source=radio", "/radio"]
_JSON_CT = [
    "application/json",
    "application/json; charset=utf-8",
    "application/json;charset=UTF-8",
    "application/json; charset=UTF-8",
]


def _rand_ua():
    chrome = (f"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
              f"(KHTML, like Gecko) Chrome/{random.randint(110, 132)}.0."
              f"{random.randint(0, 9999)}.{random.randint(0, 200)} Safari/537.36")
    firefox = (f"Mozilla/5.0 (X11; Linux x86_64; rv:{random.randint(100, 136)}.0) "
               f"Gecko/20100101 Firefox/{random.randint(100, 136)}.0")
    safari = (f"Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
              f"AppleWebKit/605.1.15 (KHTML, like Gecko) Version/"
              f"{random.randint(15, 18)}.{random.randint(0, 6)} Safari/605.1.15")
    edge = (f"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            f"(KHTML, like Gecko) Chrome/{random.randint(110, 132)}.0."
            f"{random.randint(0, 9999)}.{random.randint(0, 200)} Safari/537.36 "
            f"Edg/{random.randint(110, 132)}.0.{random.randint(0, 2000)}."
            f"{random.randint(0, 100)}")
    curl = f"curl/{random.randint(7, 8)}.{random.randint(0, 9)}.{random.randint(0, 9)}"
    return random.choice([chrome, firefox, safari, edge, curl])


def _rand_header_name(name):
    r = random.random()
    if r < 0.25:
        return name.lower()
    if r < 0.5:
        return name.upper()
    return name


def _rand_headers(url, json_body=False, identity_encoding=False):
    parts = urlsplit(url)
    base = f"{parts.scheme}://{parts.netloc}"
    h = {}

    def put(name, value):
        h[_rand_header_name(name)] = value

    put("User-Agent", _rand_ua())
    put("Accept", random.choice(_ACCEPT_POOL))
    put("Accept-Language", random.choice(_LANG_POOL))
    put("Accept-Encoding", _rand_accept_encoding(identity=identity_encoding))
    put("Connection", random.choice(["keep-alive", "Keep-Alive", "keep-alive"]))
    if random.random() < 0.7:
        put("Cache-Control", random.choice(_CACHE_POOL))
    if random.random() < 0.4:
        put("Pragma", random.choice(["no-cache", ""]))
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
    if random.random() < 0.3:
        put("X-Correlation-Id", _rand_hex(random.choice([16, 32])))
    if json_body and random.random() < 0.25:
        put("Sec-Ch-Ua", f'"Chromium";v="{random.randint(110, 132)}", "Not=A?Brand";v="24"')
    if json_body:
        put("Content-Type", random.choice(_JSON_CT))
    items = list(h.items())
    random.shuffle(items)
    return dict(items)


_DECOY_KEYS = ["client", "ts", "nonce", "locale", "trace", "version",
               "session_hint", "v"]


def _encode_json(obj):
    data = dict(obj)
    if random.random() < 0.6:
        for _ in range(random.randint(0, 2)):
            key = random.choice(_DECOY_KEYS) + "_" + _rand_hex(random.choice([4, 8]))
            data[key] = random.choice([
                _rand_hex(random.choice([8, 12, 16])),
                random.randint(0, 10 ** 9),
                random.choice([True, False]),
                _rand_text(3, 20),
            ])
    items = list(data.items())
    random.shuffle(items)
    data = dict(items)
    r = random.random()
    if r < 0.4:
        text = json.dumps(data, separators=(",", ":"))
    elif r < 0.8:
        text = json.dumps(data, separators=(", ", ": "))
    else:
        text = json.dumps(data, indent=random.choice([1, 2, 4]),
                          separators=random.choice([(",", ": "), (", ", ": ")]))
    text += random.choice(["", "\n", " ", "\r\n"])
    return text.encode("utf-8")


class _RandomSession(requests.Session):
    """requests.Session with per-request randomized non-semantic headers/body.

    Everything that may affect the server or the checker's assertions (method,
    URL, cookies, JSON semantic fields, Range, Cookie) is preserved; only
    non-critical presentation is randomized. In particular Accept-Encoding is
    always overridden, because otherwise it is a static fingerprint of the
    requests/urllib3 version.
    """

    def __init__(self, *a, **kw):
        super().__init__(*a, **kw)
        self.headers.clear()

    def request(self, method, url, **kwargs):
        json_obj = kwargs.pop("json", None)
        user_headers = kwargs.pop("headers", None) or {}
        parts = urlsplit(url)
        identity = parts.path.endswith("/radio/stream") or any(
            k.lower() == "range" for k in user_headers)
        headers = _rand_headers(url, json_body=json_obj is not None,
                                identity_encoding=identity)
        for key, value in user_headers.items():
            for existing in list(headers.keys()):
                if existing.lower() == key.lower():
                    headers.pop(existing, None)
            headers[key] = value
        kwargs["headers"] = headers
        if json_obj is not None:
            kwargs["data"] = _encode_json(json_obj)
        return super().request(method, url, **kwargs)


def _session():
    """Randomized, pooled keep-alive HTTP session."""
    s = _RandomSession()
    retry = Retry(total=3, connect=3, read=3, status=3, backoff_factor=0.1,
                  status_forcelist=(502, 503, 504),
                  allowed_methods=frozenset(("GET", "POST", "HEAD")))
    adapter = HTTPAdapter(pool_connections=8, pool_maxsize=16, max_retries=retry)
    s.mount("http://", adapter)
    s.mount("https://", adapter)
    return s


# Shared cookie-less session for the anonymous (unauthenticated) checks:
# keep-alive without ever logging in, so it never carries an auth cookie.
_ANON = _session()


def register(base_url, s, username, password):
    r = s.post(f"{base_url}/register", json={"username": username, "password": password}, timeout=TIMEOUT)
    r.raise_for_status()
    return r.json()["user_id"]


def login(base_url, s, username, password):
    r = s.post(f"{base_url}/login", json={"username": username, "password": password}, timeout=TIMEOUT)
    r.raise_for_status()
    return r.json()


def _create_playlist(base_url, s, title, description=None):
    payload = {"title": title}
    if description is not None:
        payload["description"] = description
    r = s.post(f"{base_url}/playlists", json=payload, timeout=TIMEOUT)
    _authed(r, "create playlist")
    return r.json()["playlist_id"]


def _becomes_friends(base_url, inviter, accepter, a_username, b_username):
    r = inviter.post(f"{base_url}/friends/invite", json={"username": b_username}, timeout=TIMEOUT)
    _authed(r, "send friend invite")
    r = accepter.post(f"{base_url}/friends/accept", json={"username": a_username}, timeout=TIMEOUT)
    _authed(r, "accept friend invite")


def check_baseline(base_url):
    """Full happy path plus negative/authorization checks: register and
    login two users, playlist create/list/view, comment visibility and
    authorship, friendship gating, profile visibility, the public radio
    stream, and session invalidation on logout.

    Raises AssertionError with a human-readable reason on any failure.
    """
    sa, sb, sc = _session(), _session(), _session()
    ua, pa = _rand_user()
    ub, pb = _rand_user()
    uc, pc = _rand_user()
    ud, pd = _rand_user()
    title = _rand_text(5, 40)
    desc = _rand_text(3, 80)
    comment_text = _rand_text(3, 60)
    about_text = _rand_text(3, 120)
    missing_user = "no_such_" + _rand_hex(10)
    missing_path = "/not-a-route-" + _rand_hex(8)
    missing_playlist = random.randint(10 ** 8, 10 ** 9)

    # --- landing page and unknown routes ---
    r = _ANON.get(f"{base_url}/", timeout=TIMEOUT)
    r.raise_for_status()
    assert "Radio" in r.text, "landing page did not render"

    r = _ANON.get(f"{base_url}{missing_path}", timeout=TIMEOUT)
    assert r.status_code == 404, f"unknown route should be 404, got {r.status_code}"

    # --- registration ---
    ida = register(base_url, sa, ua, pa)
    idb = register(base_url, sb, ub, pb)
    register(base_url, sc, uc, pc)
    idd = register(base_url, _session(), ud, pd)
    assert ida != idb, "two distinct users were assigned the same id"

    r = _ANON.post(f"{base_url}/register", json={"username": ua, "password": pa}, timeout=TIMEOUT)
    assert r.status_code == 409, f"duplicate registration should be 409, got {r.status_code}"

    r = _ANON.post(f"{base_url}/register", json={"username": "", "password": "x"}, timeout=TIMEOUT)
    assert r.status_code == 400, f"registration without a username should be 400, got {r.status_code}"

    # --- login ---
    r = _ANON.post(f"{base_url}/login", json={"username": ua, "password": "wrong-password"}, timeout=TIMEOUT)
    assert r.status_code == 401, f"login with a wrong password should be 401, got {r.status_code}"

    # fresh, throwaway session on a dedicated account: this login sets a
    # cookie, and must not contaminate the sessions used below nor log a
    # primary account in twice.
    r = _session().post(f"{base_url}/login", json={"username": ud, "password": pd}, timeout=TIMEOUT)
    r.raise_for_status()
    cookie = r.headers.get("Set-Cookie", "")
    assert "session=" in cookie, "login did not set a session cookie"
    assert "HttpOnly" in cookie, "session cookie is not HttpOnly"
    assert r.json()["user_id"] == idd, "login user_id does not match register user_id"

    login(base_url, sa, ua, pa)
    lb = login(base_url, sb, ub, pb)
    login(base_url, sc, uc, pc)
    assert lb["user_id"] == idb, "login user_id does not match register user_id"

    # --- playlist creation, listing and access control ---
    playlist_id = _create_playlist(base_url, sa, title, desc)

    r = sa.get(f"{base_url}/playlists", timeout=TIMEOUT)
    _authed(r, "list own playlists")
    assert playlist_id in r.json().get("playlists", []), "created playlist missing from own list"

    r = _ANON.get(f"{base_url}/playlists", timeout=TIMEOUT)
    assert r.status_code == 401, f"anonymous playlist list should be 401, got {r.status_code}"
    r = _ANON.get(f"{base_url}/playlists/{playlist_id}", timeout=TIMEOUT)
    assert r.status_code == 401, f"anonymous playlist view should be 401, got {r.status_code}"

    r = sa.get(f"{base_url}/playlists/{playlist_id}", timeout=TIMEOUT)
    _authed(r, "view own playlist")
    body = r.json()
    assert body["owner_uid"] == ida, "playlist owner_uid is wrong"
    assert body["title"] == title, "playlist title was not stored"
    assert body["description"] == desc, "playlist description was not stored"
    assert body["comments"] == [], "a fresh playlist should have no comments"

    r = sb.get(f"{base_url}/playlists/{playlist_id}", timeout=TIMEOUT)
    assert r.status_code == 403, f"a stranger viewing a playlist should get 403, got {r.status_code}"
    r = sb.post(f"{base_url}/playlists/{playlist_id}/comments", json={"body": "sneaky"}, timeout=TIMEOUT)
    assert r.status_code == 403, f"a stranger commenting should get 403, got {r.status_code}"
    r = sc.get(f"{base_url}/profile/{ua}", timeout=TIMEOUT)
    assert r.status_code == 403, f"a stranger viewing a profile should get 403, got {r.status_code}"

    r = sa.get(f"{base_url}/playlists/{missing_playlist}", timeout=TIMEOUT)
    assert r.status_code == 404, f"viewing a missing playlist should be 404, got {r.status_code}"

    r = sa.post(f"{base_url}/playlists", json={"description": _rand_text(3, 20)}, timeout=TIMEOUT)
    assert r.status_code == 400, f"creating a playlist without a title should be 400, got {r.status_code}"
    r = sa.post(f"{base_url}/playlists/{playlist_id}/comments", json={"body": ""}, timeout=TIMEOUT)
    assert r.status_code == 400, f"an empty comment should be 400, got {r.status_code}"

    # --- friendship gating ---
    r = sa.post(f"{base_url}/friends/invite", json={"username": ub}, timeout=TIMEOUT)
    _authed(r, "send friend invite")
    r = sb.get(f"{base_url}/playlists/{playlist_id}", timeout=TIMEOUT)
    assert r.status_code == 403, "a pending invite must not grant playlist access"

    _becomes_friends(base_url, sa, sb, ua, ub)

    r = sb.get(f"{base_url}/playlists/{playlist_id}", timeout=TIMEOUT)
    _authed(r, "friend views playlist")
    assert r.json()["owner_uid"] == ida, "friend saw the wrong playlist owner"

    # --- comments: visibility and authorship ---
    r = sb.post(f"{base_url}/playlists/{playlist_id}/comments", json={"body": comment_text}, timeout=TIMEOUT)
    _authed(r, "friend comments")
    comment_id = r.json().get("comment_id")

    r = sa.get(f"{base_url}/playlists/{playlist_id}", timeout=TIMEOUT)
    _authed(r, "view own playlist")
    comments = r.json()["comments"]
    matches = [c for c in comments if c.get("body") == comment_text]
    assert matches, "comment left by a friend is not visible to the owner"
    assert matches[0].get("author_uid") == idb, "comment author_uid is wrong"
    if comment_id is not None:
        assert matches[0].get("comment_id") == comment_id, "comment_id does not match the create response"

    # --- profiles ---
    r = sa.post(f"{base_url}/profile/me", json={"about": about_text}, timeout=TIMEOUT)
    _authed(r, "set own profile")

    r = sa.get(f"{base_url}/profile/{ua}", timeout=TIMEOUT)
    _authed(r, "owner views own profile")
    assert r.json()["about"] == about_text, "owner cannot read their own profile"
    assert r.json()["username"] == ua, "profile username is wrong"

    r = sb.get(f"{base_url}/profile/{ua}", timeout=TIMEOUT)
    _authed(r, "friend views profile")
    assert r.json()["about"] == about_text, "profile is not visible to a friend"

    r = _ANON.get(f"{base_url}/profile/{ua}", timeout=TIMEOUT)
    assert r.status_code == 401, f"anonymous profile view should be 401, got {r.status_code}"
    r = sa.get(f"{base_url}/profile/{missing_user}", timeout=TIMEOUT)
    assert r.status_code == 404, f"viewing a missing profile should be 404, got {r.status_code}"

    # --- public radio stream ---
    r = _ANON.get(f"{base_url}/radio/stream", timeout=TIMEOUT)
    r.raise_for_status()
    assert r.headers.get("Content-Type", "").startswith("audio/"), "radio stream content-type is not audio/*"
    assert r.headers.get("Accept-Ranges", "").lower() == "bytes", "radio stream does not advertise byte ranges"
    assert r.content[:4] == b"RIFF" and r.content[8:12] == b"WAVE", "radio stream is not a WAV file"
    assert len(r.content) > 1000, "radio stream is suspiciously small"

    # --- logout actually invalidates the session server-side ---
    token = sa.cookies.get("session")
    r = sa.post(f"{base_url}/logout", timeout=TIMEOUT)
    r.raise_for_status()
    r = _ANON.get(f"{base_url}/playlists", headers={"Cookie": f"session={token}"}, timeout=TIMEOUT)
    assert r.status_code == 401, f"session still valid after logout, got {r.status_code}"


def put_flag1(base_url, flag):
    """Playlist description."""
    s = _session()
    username, password = _rand_user()
    register(base_url, s, username, password)
    login(base_url, s, username, password)
    r = s.post(f"{base_url}/playlists", json={"title": _rand_text(5, 40), "description": flag}, timeout=TIMEOUT)
    _authed(r, "flag1: create playlist")
    playlist_id = r.json()["playlist_id"]
    return {"username": username, "password": password, "playlist_id": playlist_id}


def get_flag1(base_url, state, flag):
    s = _session()
    login(base_url, s, state["username"], state["password"])
    r = s.get(f"{base_url}/playlists/{state['playlist_id']}", timeout=TIMEOUT)
    _authed(r, "flag: read playlist")
    return flag in r.json().get("description", "")


def put_flag2(base_url, flag):
    """Comment on a playlist."""
    sa, sb = _session(), _session()
    ua, pa = _rand_user()
    ub, pb = _rand_user()
    register(base_url, sa, ua, pa)
    register(base_url, sb, ub, pb)
    login(base_url, sa, ua, pa)
    login(base_url, sb, ub, pb)

    r = sa.post(f"{base_url}/playlists", json={"title": _rand_text(5, 40)}, timeout=TIMEOUT)
    _authed(r, "flag2: create playlist")
    playlist_id = r.json()["playlist_id"]

    r = sb.post(f"{base_url}/friends/invite", json={"username": ua}, timeout=TIMEOUT)
    _authed(r, "flag2: send friend invite")
    r = sa.post(f"{base_url}/friends/accept", json={"username": ub}, timeout=TIMEOUT)
    _authed(r, "flag2: accept friend invite")

    r = sb.post(f"{base_url}/playlists/{playlist_id}/comments", json={"body": flag}, timeout=TIMEOUT)
    _authed(r, "flag2: post comment")
    return {"user_a": {"username": ua, "password": pa}, "user_b": {"username": ub, "password": pb}, "playlist_id": playlist_id}


def get_flag2(base_url, state, flag):
    s = _session()
    login(base_url, s, state["user_a"]["username"], state["user_a"]["password"])
    r = s.get(f"{base_url}/playlists/{state['playlist_id']}", timeout=TIMEOUT)
    _authed(r, "flag: read playlist")
    return any(flag in c.get("body", "") for c in r.json().get("comments", []))


def put_flag3(base_url, flag):
    """Profile about text."""
    s = _session()
    username, password = _rand_user()
    register(base_url, s, username, password)
    login(base_url, s, username, password)
    r = s.post(f"{base_url}/profile/me", json={"about": flag}, timeout=TIMEOUT)
    _authed(r, "flag3: set profile")
    return {"username": username, "password": password}


def get_flag3(base_url, state, flag):
    s = _session()
    login(base_url, s, state["username"], state["password"])
    r = s.get(f"{base_url}/profile/{state['username']}", timeout=TIMEOUT)
    _authed(r, "flag3: read profile")
    return flag in r.json().get("about", "")
