"""Bounded HTTP client for the portal's public API."""

import json
import os
import random
import time
from contextlib import AbstractContextManager
from urllib.parse import urlsplit

from transport import Transport, CONNECTION_ERRORS, PROTOCOL_ERRORS
from outcomes import Failure as Verdict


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

    def fork(self):
        """Independent cookies and CSRF state, preserving this authenticated session."""
        clone = Client(self.base)
        clone.session = self.session.fork()
        clone.csrf = self.csrf
        clone.organization = self.organization
        return clone

    def __exit__(self, *args):
        self.session.close()

    def _send(self, method, path, expected, **kwargs):
        # nginx rejects these requests before invoking SQL; auth's own 429 also
        # happens before a mutation. Never replay a timeout or another error.
        deadline = time.monotonic() + 6
        while True:
            response = self.session.request(method, self.base + path, **kwargs)
            if (
                response.status_code != 429
                or 429 in expected
                or not path.startswith("/api/auth/")
                or time.monotonic() >= deadline
            ):
                return response
            response.close()
            time.sleep(min(random.uniform(0.2, 0.5), max(0, deadline - time.monotonic())))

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
    ):
        replacement_csrf = None
        request_headers = dict(headers or {})

        if self.organization:
            request_headers["X-Organization-Id"] = self.organization

        if (
            csrf
            and method not in ("GET", "HEAD")
            and path not in ("/oauth2/token", "/oauth2/revoke", "/api/integration/telemetry")
        ):
            if self.csrf is None:
                token = self.get("/api/auth/csrf").get("token")
                require(isinstance(token, str) and bool(token), "Invalid CSRF token")

                self.csrf = token

            request_headers["X-CSRF-TOKEN"] = self.csrf

        try:
            with self._send(
                method,
                path,
                expected,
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
                    # Another session may have revoked this one. The next
                    # authenticated mutation must obtain a fresh anonymous token.
                    self.csrf = None
                if missing and response.status_code in (401, 403, 404):
                    raise Verdict.CORRUPT("Stored account or object is unavailable")

                require(
                    response.status_code in expected,
                    f"{method} {path.split('?')[0]}: unexpected HTTP {response.status_code}",
                )

                content = bytearray()

                for chunk in response.iter_content(65536):
                    content.extend(chunk)
                    require(len(content) <= 2 * 1024 * 1024, "Response is too large")

                if raw:
                    return (
                        (bytes(content), dict(response.headers)) if with_headers else bytes(content)
                    )

                try:
                    result = json.loads(content)
                except (ValueError, UnicodeError, RecursionError):
                    raise Verdict.MUMBLE("Invalid JSON response")

                require(isinstance(result, dict), "Expected a JSON object")

                if path in ("/api/auth/login", "/api/auth/register", "/api/auth/password"):
                    replacement_csrf = result.get("csrf_token")
                    require(
                        replacement_csrf is None or isinstance(replacement_csrf, str),
                        "Invalid replacement CSRF token",
                    )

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
                self.csrf = replacement_csrf or None

    def get(self, path, **kwargs):
        return self.request("GET", path, **kwargs)

    def post(self, path, body, **kwargs):
        return self.request(
            "POST", path, body=body, expected=kwargs.pop("expected", (200, 201, 202)), **kwargs
        )

    def put(self, path, body, **kwargs):
        result = self.request("PUT", path, body=body, **kwargs)
        if all(200 <= status < 300 for status in kwargs.get("expected", (200,))):
            if path.startswith("/api/members/"):
                actual = next(
                    (row for row in self.items("/api/members") if row["id"] == result["id"]),
                    None,
                )
                require(actual == result, "Membership update was not persisted")
            else:
                self.persisted(path, result)
        return result

    def persisted(self, path, expected, *, params=None):
        """Read independently and compare every field returned by the mutation."""
        actual = self.get(path, params=params)
        require(
            all(key in actual and actual[key] == value for key, value in expected.items()),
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
