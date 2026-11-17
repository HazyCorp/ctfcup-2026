"""Cache request cookies within one fixed origin; keep CookieJar's policy."""

import copy
from http.cookiejar import CookieJar
from threading import Lock
import time
from urllib.request import Request


class CookieState:
    def __init__(self):
        self.jar = CookieJar()
        self.lock = Lock()
        self._invalidate()

    def _invalidate(self):
        self.cache = {}
        self.root_only = all(cookie.path == "/" for cookie in self.jar)
        self.expires = min(
            (cookie.expires for cookie in self.jar if cookie.expires is not None),
            default=float("inf"),
        )

    def header(self, url):
        with self.lock:
            if time.time() >= self.expires:
                self.jar.clear_expired_cookies()
                self._invalidate()
            # The transport is bound to one origin. Root cookies do not depend
            # on its request path; scoped cookies use an exact-URL cache instead.
            key = None if self.root_only else url
            if key not in self.cache:
                request = Request(url)
                self.jar.add_cookie_header(request)
                self.cache[key] = request.get_header("Cookie")
            return self.cache[key]

    def receive(self, response, url):
        if not response.headers.get_all("set-cookie") and not response.headers.get_all(
            "set-cookie2"
        ):
            return
        with self.lock:
            self.jar.extract_cookies(response, Request(url))
            self._invalidate()

    def fork(self):
        clone = CookieState()
        with self.lock:
            for cookie in self.jar:
                clone.jar.set_cookie(copy.copy(cookie))
        clone._invalidate()
        return clone

    def clear(self):
        with self.lock:
            self.jar.clear()
            self._invalidate()
