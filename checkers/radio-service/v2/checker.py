#!/usr/bin/env python3
"""v2 checker (self-contained, Gornilo).

Talks only HTTP to Front's published port -- the same vantage point as an
attacking team. The local `flags.py` holds the put/get logic for the three
flags (unchanged across versions); the v2-specific functional probe
`extra_check` is inlined below.

CLI (Gornilo):
    checker.py check <hostname>
    checker.py put   <hostname> <flag_id> <flag> <vuln_id>
    checker.py get   <hostname> <flag_id> <flag> <vuln_id>
    checker.py info
"""
import json

import requests
from gornilo import (CheckRequest, GetRequest, NewChecker, PutRequest,
                     Verdict, VulnChecker)

import flags
from flags import (TIMEOUT, check_baseline, _create_playlist, _rand_user,
                   _ANON, _session, login, register)

checker = NewChecker()

PORT = 8080


def _base_url(hostname: str) -> str:
    """Base URL for the published HTTP front.

    The checksystem passes only the host/IP in ``hostname`` (the service
    ``tcp_port`` is not appended), so default to the published port 8080. An
    explicit ``host:port`` (used in local testing) is kept as is.
    """
    host = hostname.strip()
    if ":" not in host:
        host = f"{host}:{PORT}"
    return f"http://{host}"



def extra_check(base_url):
    s = _session()
    username, password = _rand_user()
    register(base_url, s, username, password)
    login(base_url, s, username, password)

    playlist_id = _create_playlist(base_url, s, flags._rand_text(5, 40))

    r = s.get(f"{base_url}/feed", timeout=TIMEOUT)
    flags._authed(r, "feed")
    body = r.json()
    assert "activity" in body, "feed response missing 'activity' field"
    assert playlist_id in body["activity"], "a freshly created playlist is missing from the feed"

    r = _ANON.get(f"{base_url}/feed", timeout=TIMEOUT)
    assert r.status_code == 401, f"anonymous feed should be 401, got {r.status_code}"


@checker.define_check
def check_service(request: CheckRequest) -> Verdict:
    base_url = _base_url(request.hostname)
    try:
        flags.check_baseline(base_url)
        extra_check(base_url)
    except AssertionError as e:
        return Verdict.MUMBLE(str(e) or "functional check failed")
    except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
        return Verdict.DOWN(f"service unreachable: {e}")
    except requests.HTTPError as e:
        return Verdict.MUMBLE(f"service returned an unexpected status: {e}")
    return Verdict.OK()


@checker.define_vuln("flag_id is a playlist description")
class PlaylistDescriptionChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        try:
            state = flags.put_flag1(base_url, request.flag)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (AssertionError, requests.HTTPError) as e:
            return Verdict.MUMBLE(str(e))
        # attack_data (public): where the flag lives, no secrets
        locator = {"vuln": 1, "username": state["username"], "playlist_id": state["playlist_id"]}
        return Verdict.OK_WITH_FLAG_ID(json.dumps(locator), json.dumps(state))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        state = json.loads(request.flag_id)
        try:
            found = flags.get_flag1(base_url, state, request.flag)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (requests.HTTPError, AssertionError) as e:
            return Verdict.MUMBLE(str(e))
        return Verdict.OK() if found else Verdict.CORRUPT("flag not found in playlist description")


@checker.define_vuln("flag_id is a playlist comment")
class CommentChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        try:
            state = flags.put_flag2(base_url, request.flag)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (AssertionError, requests.HTTPError) as e:
            return Verdict.MUMBLE(str(e))
        locator = {"vuln": 2, "username": state["user_a"]["username"], "playlist_id": state["playlist_id"]}
        return Verdict.OK_WITH_FLAG_ID(json.dumps(locator), json.dumps(state))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        state = json.loads(request.flag_id)
        try:
            found = flags.get_flag2(base_url, state, request.flag)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (requests.HTTPError, AssertionError) as e:
            return Verdict.MUMBLE(str(e))
        return Verdict.OK() if found else Verdict.CORRUPT("flag not found in playlist comments")


@checker.define_vuln("flag_id is a profile about text")
class ProfileChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        try:
            state = flags.put_flag3(base_url, request.flag)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (AssertionError, requests.HTTPError) as e:
            return Verdict.MUMBLE(str(e))
        locator = {"vuln": 3, "username": state["username"]}
        return Verdict.OK_WITH_FLAG_ID(json.dumps(locator), json.dumps(state))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        state = json.loads(request.flag_id)
        try:
            found = flags.get_flag3(base_url, state, request.flag)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (requests.HTTPError, AssertionError) as e:
            return Verdict.MUMBLE(str(e))
        return Verdict.OK() if found else Verdict.CORRUPT("flag not found in profile about text")


if __name__ == "__main__":
    checker.run()
