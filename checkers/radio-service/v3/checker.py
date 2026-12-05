#!/usr/bin/env python3
"""v3 checker (self-contained, Gornilo).

Talks only HTTP to Front's published port -- the same vantage point as an
attacking team. The local `flags.py` holds the put/get logic for the three
flags (unchanged across versions); the v3-specific functional probe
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



def _retry_verdict(exc):
    """Map requests.exceptions.RetryError (retries exhausted) to a verdict.

    'too many 502/503/504' means the service/an HTTP gateway in front of it is
    unavailable -> DOWN. Other retry failures are treated as MUMBLE.
    """
    text = str(exc)
    for code in (502, 503, 504):
        if f"too many {code}" in text:
            return Verdict.DOWN(f"service gateway returned {code} after retries")
    return Verdict.MUMBLE(f"request failed after retries: {exc}")


_JSON_DECODE_ERROR = getattr(requests.exceptions, "JSONDecodeError", None)


def extra_check(base_url):
    sa, sb = _session(), _session()
    ua, pa = _rand_user()
    ub, pb = _rand_user()
    register(base_url, sa, ua, pa)
    register(base_url, sb, ub, pb)
    login(base_url, sa, ua, pa)
    login(base_url, sb, ub, pb)

    r = sb.post(f"{base_url}/friends/invite", json={"username": ua}, timeout=TIMEOUT)
    flags._authed(r, "friends: invite")
    r = sa.post(f"{base_url}/friends/accept", json={"username": ub}, timeout=TIMEOUT)
    flags._authed(r, "friends: accept")
    r = sa.post(f"{base_url}/friends/revoke", json={"username": ub}, timeout=TIMEOUT)
    flags._authed(r, "friends: revoke")

    r = sb.post(f"{base_url}/friends/invite", json={"username": ua}, timeout=TIMEOUT)
    flags._authed(r, "friends: invite")
    r = sa.post(f"{base_url}/friends/reject", json={"username": ub}, timeout=TIMEOUT)
    flags._authed(r, "friends: reject")

    for version in (0, 1, 2):
        r = _ANON.get(f"{base_url}/api/ping", headers={"X-API-Version": str(version)}, timeout=TIMEOUT)
        r.raise_for_status()
        body = r.json()
        assert body.get("status") == "ok", f"/api/ping status is not ok: {body!r}"
        assert body.get("format"), f"/api/ping returned no format for version {version}"

    r = _ANON.get(f"{base_url}/api/ping", timeout=TIMEOUT)
    r.raise_for_status()


@checker.define_check
def check_service(request: CheckRequest) -> Verdict:
    base_url = _base_url(request.hostname)
    try:
        flags.check_baseline(base_url)
        extra_check(base_url)
    except AssertionError as e:
        return Verdict.MUMBLE(str(e) or "functional check failed")
    except requests.exceptions.RetryError as e:
        return _retry_verdict(e)
    except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
        return Verdict.DOWN(f"service unreachable: {e}")
    except requests.HTTPError as e:
        return Verdict.MUMBLE(f"service returned an unexpected status: {e}")
    except requests.exceptions.RequestException as e:
        if _JSON_DECODE_ERROR is not None and isinstance(e, _JSON_DECODE_ERROR):
            return Verdict.MUMBLE(f"service returned invalid JSON: {e}")
        return Verdict.DOWN(f"transport failure: {e}")
    except (KeyError, TypeError, AttributeError, IndexError) as e:
        return Verdict.MUMBLE(f"service returned an unexpected response: {e!r}")
    return Verdict.OK()


@checker.define_vuln("flag_id is a playlist description")
class PlaylistDescriptionChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        try:
            state = flags.put_flag1(base_url, request.flag)
        except requests.exceptions.RetryError as e:
            return _retry_verdict(e)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (AssertionError, requests.HTTPError) as e:
            return Verdict.MUMBLE(str(e))
        except requests.exceptions.RequestException as e:
            if _JSON_DECODE_ERROR is not None and isinstance(e, _JSON_DECODE_ERROR):
                return Verdict.MUMBLE(f"service returned invalid JSON: {e}")
            return Verdict.DOWN(f"transport failure: {e}")
        except (KeyError, TypeError, AttributeError, IndexError) as e:
            return Verdict.MUMBLE(f"service returned an unexpected response: {e!r}")
        # attack_data (public): where the flag lives, no secrets
        locator = {"vuln": 1, "username": state["username"], "playlist_id": state["playlist_id"]}
        return Verdict.OK_WITH_FLAG_ID(json.dumps(locator), json.dumps(state))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        state = json.loads(request.flag_id)
        try:
            found = flags.get_flag1(base_url, state, request.flag)
        except requests.exceptions.RetryError as e:
            return _retry_verdict(e)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (requests.HTTPError, AssertionError) as e:
            return Verdict.MUMBLE(str(e))
        except requests.exceptions.RequestException as e:
            if _JSON_DECODE_ERROR is not None and isinstance(e, _JSON_DECODE_ERROR):
                return Verdict.MUMBLE(f"service returned invalid JSON: {e}")
            return Verdict.DOWN(f"transport failure: {e}")
        except (KeyError, TypeError, AttributeError, IndexError) as e:
            return Verdict.MUMBLE(f"service returned an unexpected response: {e!r}")
        return Verdict.OK() if found else Verdict.CORRUPT("flag not found in playlist description")


@checker.define_vuln("flag_id is a playlist comment")
class CommentChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        try:
            state = flags.put_flag2(base_url, request.flag)
        except requests.exceptions.RetryError as e:
            return _retry_verdict(e)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (AssertionError, requests.HTTPError) as e:
            return Verdict.MUMBLE(str(e))
        except requests.exceptions.RequestException as e:
            if _JSON_DECODE_ERROR is not None and isinstance(e, _JSON_DECODE_ERROR):
                return Verdict.MUMBLE(f"service returned invalid JSON: {e}")
            return Verdict.DOWN(f"transport failure: {e}")
        except (KeyError, TypeError, AttributeError, IndexError) as e:
            return Verdict.MUMBLE(f"service returned an unexpected response: {e!r}")
        locator = {"vuln": 2, "username": state["user_a"]["username"], "playlist_id": state["playlist_id"]}
        return Verdict.OK_WITH_FLAG_ID(json.dumps(locator), json.dumps(state))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        state = json.loads(request.flag_id)
        try:
            found = flags.get_flag2(base_url, state, request.flag)
        except requests.exceptions.RetryError as e:
            return _retry_verdict(e)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (requests.HTTPError, AssertionError) as e:
            return Verdict.MUMBLE(str(e))
        except requests.exceptions.RequestException as e:
            if _JSON_DECODE_ERROR is not None and isinstance(e, _JSON_DECODE_ERROR):
                return Verdict.MUMBLE(f"service returned invalid JSON: {e}")
            return Verdict.DOWN(f"transport failure: {e}")
        except (KeyError, TypeError, AttributeError, IndexError) as e:
            return Verdict.MUMBLE(f"service returned an unexpected response: {e!r}")
        return Verdict.OK() if found else Verdict.CORRUPT("flag not found in playlist comments")


@checker.define_vuln("flag_id is a profile about text")
class ProfileChecker(VulnChecker):
    @staticmethod
    def put(request: PutRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        try:
            state = flags.put_flag3(base_url, request.flag)
        except requests.exceptions.RetryError as e:
            return _retry_verdict(e)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (AssertionError, requests.HTTPError) as e:
            return Verdict.MUMBLE(str(e))
        except requests.exceptions.RequestException as e:
            if _JSON_DECODE_ERROR is not None and isinstance(e, _JSON_DECODE_ERROR):
                return Verdict.MUMBLE(f"service returned invalid JSON: {e}")
            return Verdict.DOWN(f"transport failure: {e}")
        except (KeyError, TypeError, AttributeError, IndexError) as e:
            return Verdict.MUMBLE(f"service returned an unexpected response: {e!r}")
        locator = {"vuln": 3, "username": state["username"]}
        return Verdict.OK_WITH_FLAG_ID(json.dumps(locator), json.dumps(state))

    @staticmethod
    def get(request: GetRequest) -> Verdict:
        base_url = _base_url(request.hostname)
        state = json.loads(request.flag_id)
        try:
            found = flags.get_flag3(base_url, state, request.flag)
        except requests.exceptions.RetryError as e:
            return _retry_verdict(e)
        except (requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
            return Verdict.DOWN(f"service unreachable: {e}")
        except (requests.HTTPError, AssertionError) as e:
            return Verdict.MUMBLE(str(e))
        except requests.exceptions.RequestException as e:
            if _JSON_DECODE_ERROR is not None and isinstance(e, _JSON_DECODE_ERROR):
                return Verdict.MUMBLE(f"service returned invalid JSON: {e}")
            return Verdict.DOWN(f"transport failure: {e}")
        except (KeyError, TypeError, AttributeError, IndexError) as e:
            return Verdict.MUMBLE(f"service returned an unexpected response: {e!r}")
        return Verdict.OK() if found else Verdict.CORRUPT("flag not found in profile about text")


if __name__ == "__main__":
    checker.run()
