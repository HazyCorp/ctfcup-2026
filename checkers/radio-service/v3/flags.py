"""Unchanging put/get logic for the three flags.

The HTTP contract for playlists, comments and profiles is identical
across all versions, so this module never needs to change per round --
only checker/checks/v{1..4}.py (the functionality probe) does.
"""
import random
import string

import requests
from requests.adapters import HTTPAdapter
from urllib3.util.retry import Retry

TIMEOUT = 10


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


def _rand_user():
    suffix = "".join(random.choices(string.ascii_lowercase + string.digits, k=10))
    return f"u_{suffix}", f"pw_{suffix}"


def _session():
    """Pooled keep-alive HTTP session. Reuses one TCP connection across
    requests (so the server forks at most once per session, not per request).
    Retries only transient transport/5xx failures -- the happy path is
    unaffected."""
    s = requests.Session()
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

    # --- landing page and unknown routes ---
    r = _ANON.get(f"{base_url}/", timeout=TIMEOUT)
    r.raise_for_status()
    assert "Radio" in r.text, "landing page did not render"

    r = _ANON.get(f"{base_url}/definitely-not-a-route", timeout=TIMEOUT)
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
    playlist_id = _create_playlist(base_url, sa, "check playlist", "hello")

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
    assert body["title"] == "check playlist", "playlist title was not stored"
    assert body["description"] == "hello", "playlist description was not stored"
    assert body["comments"] == [], "a fresh playlist should have no comments"

    r = sb.get(f"{base_url}/playlists/{playlist_id}", timeout=TIMEOUT)
    assert r.status_code == 403, f"a stranger viewing a playlist should get 403, got {r.status_code}"
    r = sb.post(f"{base_url}/playlists/{playlist_id}/comments", json={"body": "sneaky"}, timeout=TIMEOUT)
    assert r.status_code == 403, f"a stranger commenting should get 403, got {r.status_code}"
    r = sc.get(f"{base_url}/profile/{ua}", timeout=TIMEOUT)
    assert r.status_code == 403, f"a stranger viewing a profile should get 403, got {r.status_code}"

    r = sa.get(f"{base_url}/playlists/999999999", timeout=TIMEOUT)
    assert r.status_code == 404, f"viewing a missing playlist should be 404, got {r.status_code}"

    r = sa.post(f"{base_url}/playlists", json={"description": "no title"}, timeout=TIMEOUT)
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
    r = sb.post(f"{base_url}/playlists/{playlist_id}/comments", json={"body": "nice mix"}, timeout=TIMEOUT)
    _authed(r, "friend comments")
    comment_id = r.json().get("comment_id")

    r = sa.get(f"{base_url}/playlists/{playlist_id}", timeout=TIMEOUT)
    _authed(r, "view own playlist")
    comments = r.json()["comments"]
    matches = [c for c in comments if c.get("body") == "nice mix"]
    assert matches, "comment left by a friend is not visible to the owner"
    assert matches[0].get("author_uid") == idb, "comment author_uid is wrong"
    if comment_id is not None:
        assert matches[0].get("comment_id") == comment_id, "comment_id does not match the create response"

    # --- profiles ---
    r = sa.post(f"{base_url}/profile/me", json={"about": "just a listener"}, timeout=TIMEOUT)
    _authed(r, "set own profile")

    r = sa.get(f"{base_url}/profile/{ua}", timeout=TIMEOUT)
    _authed(r, "owner views own profile")
    assert r.json()["about"] == "just a listener", "owner cannot read their own profile"
    assert r.json()["username"] == ua, "profile username is wrong"

    r = sb.get(f"{base_url}/profile/{ua}", timeout=TIMEOUT)
    _authed(r, "friend views profile")
    assert r.json()["about"] == "just a listener", "profile is not visible to a friend"

    r = _ANON.get(f"{base_url}/profile/{ua}", timeout=TIMEOUT)
    assert r.status_code == 401, f"anonymous profile view should be 401, got {r.status_code}"
    r = sa.get(f"{base_url}/profile/no_such_user_xyz", timeout=TIMEOUT)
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
    r = s.post(f"{base_url}/playlists", json={"title": "flag playlist", "description": flag}, timeout=TIMEOUT)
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

    r = sa.post(f"{base_url}/playlists", json={"title": "flag playlist"}, timeout=TIMEOUT)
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
