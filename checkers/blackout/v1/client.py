"""Bounded HTTP client for the portal's public API."""

import json
import os
from contextlib import AbstractContextManager
from urllib.parse import urlsplit

from transport import Transport, CONNECTION_ERRORS, PROTOCOL_ERRORS
from gornilo import Verdict


def require(condition, message):
    if not condition:
        raise Verdict.MUMBLE(message)


def base_url(hostname):
    port = int(os.environ.get("CHECKER_PORT", "8080"))
    if "://" in hostname:
        parts = urlsplit(hostname)
        if (
            parts.scheme not in ("http", "https")
            or not parts.hostname
            or parts.path not in ("", "/")
            or parts.query
            or parts.fragment
            or parts.username
        ):
            raise Verdict.CHECKER_ERROR("Invalid target URL")
        return hostname.rstrip("/")
    if hostname.count(":") > 1 and not hostname.startswith("["):
        hostname = f"[{hostname}]"
    parts = urlsplit("http://" + hostname)
    return f"http://{hostname}" + (f":{port}" if parts.port is None else "")


class Client(AbstractContextManager):
    def __init__(self, hostname):
        self.base = base_url(hostname)
        self.session = Transport(self.base)
        self.csrf = None
        self.organization = None

    def __exit__(self, *args):
        self.session.close()

    def fork(self):
        clone = Client(self.base)
        clone.session = self.session.fork()
        clone.csrf = self.csrf
        clone.organization = self.organization
        return clone

    def request(
        self,
        method,
        path,
        *,
        body=None,
        data=None,
        headers=None,
        expected=(200,),
        raw=False,
        missing=False,
        params=None,
        auth=None,
        csrf=True,
        with_headers=False,
        first_event=False,
    ):
        request_headers = dict(headers or {})
        if self.organization:
            request_headers["X-Organization-Id"] = self.organization
        if (
            csrf
            and method not in ("GET", "HEAD")
            and path
            not in (
                "/oauth2/token",
                "/oauth2/revoke",
                "/oauth2/introspect",
                "/api/integration/telemetry",
            )
        ):
            if self.csrf is None:
                token = self.get("/api/auth/csrf").get("token")
                require(isinstance(token, str) and bool(token), "Invalid CSRF token")
                self.csrf = token
            request_headers["X-CSRF-TOKEN"] = self.csrf
        try:
            with self.session.request(
                method,
                self.base + path,
                json=body,
                data=data,
                headers=request_headers,
                params=params,
                auth=auth,
                timeout=(3, 7),
                allow_redirects=False,
                stream=True,
            ) as response:
                if response.status_code == 401:
                    self.csrf = None
                if missing and response.status_code in (401, 403, 404):
                    raise Verdict.CORRUPT("Stored account or object is unavailable")
                require(
                    response.status_code in expected,
                    f"{method} {path.split('?')[0]}: unexpected HTTP {response.status_code}",
                )
                content = bytearray()
                for chunk in response.iter_content(1 if first_event else 65536):
                    content.extend(chunk)
                    require(len(content) <= 2 * 1024 * 1024, "Response is too large")
                    if first_event and content.endswith(b"\n\n"):
                        break
                if raw:
                    return (
                        (bytes(content), dict(response.headers)) if with_headers else bytes(content)
                    )
                try:
                    result = json.loads(content)
                except (ValueError, UnicodeError, RecursionError):
                    raise Verdict.MUMBLE("Invalid JSON response")
                require(isinstance(result, dict), "Expected a JSON object")
                return result
        except CONNECTION_ERRORS:
            raise Verdict.DOWN("Connection failed or timed out")
        except PROTOCOL_ERRORS:
            raise Verdict.MUMBLE("Invalid HTTP response")
        finally:
            if path in (
                "/api/auth/login",
                "/api/auth/register",
                "/api/auth/logout",
                "/api/auth/password",
                "/api/auth/reset",
            ):
                self.csrf = None

    def get(self, path, **kwargs):
        return self.request("GET", path, **kwargs)

    def post(self, path, body, **kwargs):
        return self.request(
            "POST", path, body=body, expected=kwargs.pop("expected", (200, 201, 202)), **kwargs
        )

    def put(self, path, body, **kwargs):
        result = self.request("PUT", path, body=body, **kwargs)
        if all(200 <= status < 300 for status in kwargs.get("expected", (200,))):
            self.persisted(path, result)
        return result

    def persisted(self, path, expected):
        collection = path.rsplit("/", 1)[0]
        if collection in ("/api/members", "/api/topology", "/api/shifts", "/api/planned-outages"):
            actual = next(
                (row for row in self.items(collection) if row["id"] == expected["id"]), None
            )
        else:
            actual = self.get(path)
        require(
            isinstance(actual, dict)
            and all(key in actual and actual[key] == value for key, value in expected.items()),
            "Mutation was not persisted: " + path,
        )
        return actual

    def items(self, path, **kwargs):
        items = self.get(path, **kwargs).get("items")
        require(
            isinstance(items, list) and all(isinstance(x, dict) for x in items),
            "Invalid object list",
        )
        return items
