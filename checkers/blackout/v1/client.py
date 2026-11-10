"""Bounded HTTP client for the portal's public API."""

import json
import logging
import os
from contextlib import AbstractContextManager
from urllib.parse import urlsplit

import requests
from gornilo import Verdict


def require(condition, message):
    if not condition:
        raise Verdict.MUMBLE(message)


def base_url(hostname):
    port = int(os.environ.get("CHECKER_PORT", "8080"))
    if "://" in hostname:
        parts = urlsplit(hostname)
        if parts.scheme not in ("http", "https") or not parts.hostname or parts.path not in ("", "/") or parts.query or parts.fragment or parts.username:
            raise Verdict.CHECKER_ERROR("Invalid target URL")
        return hostname.rstrip("/")
    if hostname.count(":") > 1 and not hostname.startswith("["):
        hostname = f"[{hostname}]"
    parts = urlsplit("http://" + hostname)
    return f"http://{hostname}" + (f":{port}" if parts.port is None else "")


class Client(AbstractContextManager):
    def __init__(self, hostname):
        self.base = base_url(hostname)
        self.session = requests.Session()
        self.session.trust_env = False
        self.csrf = None
        self.organization = None
        # Gornilo enables DEBUG globally. Do not expose request details in logs.
        logging.getLogger("urllib3").setLevel(logging.WARNING)

    def __exit__(self, *args):
        self.session.close()

    def request(self, method, path, *, body=None, data=None, headers=None,
                expected=(200,), raw=False, missing=False, params=None):
        request_headers = dict(headers or {})
        if self.organization:
            request_headers["X-Organization-Id"] = self.organization
        if method not in ("GET", "HEAD"):
            if self.csrf is None:
                token = self.get("/api/auth/csrf").get("token")
                require(isinstance(token, str) and bool(token), "Invalid CSRF token")
                self.csrf = token
            request_headers["X-CSRF-TOKEN"] = self.csrf
        try:
            with self.session.request(
                method, self.base + path, json=body, data=data, headers=request_headers,
                params=params, timeout=(3, 7), allow_redirects=False, stream=True,
            ) as response:
                if missing and response.status_code in (401, 403, 404):
                    raise Verdict.CORRUPT("Stored account or object is unavailable")
                require(response.status_code in expected,
                        f"{method} {path.split('?')[0]}: unexpected HTTP {response.status_code}")
                content = bytearray()
                for chunk in response.iter_content(65536):
                    content.extend(chunk)
                    require(len(content) <= 2 * 1024 * 1024, "Response is too large")
                if raw:
                    return bytes(content)
                try:
                    result = json.loads(content)
                except (ValueError, UnicodeError, RecursionError):
                    raise Verdict.MUMBLE("Invalid JSON response")
                require(isinstance(result, dict), "Expected a JSON object")
                return result
        except (requests.Timeout, requests.ConnectionError):
            raise Verdict.DOWN("Connection failed or timed out")
        except requests.RequestException:
            raise Verdict.MUMBLE("Invalid HTTP response")
        finally:
            if path in ("/api/auth/login", "/api/auth/register", "/api/auth/logout"):
                self.csrf = None

    def get(self, path, **kwargs):
        return self.request("GET", path, **kwargs)

    def post(self, path, body, **kwargs):
        return self.request("POST", path, body=body, expected=(200, 201, 202), **kwargs)

    def put(self, path, body):
        return self.request("PUT", path, body=body)

    def items(self, path, **kwargs):
        items = self.get(path, **kwargs).get("items")
        require(isinstance(items, list) and all(isinstance(x, dict) for x in items),
                "Invalid object list")
        return items
