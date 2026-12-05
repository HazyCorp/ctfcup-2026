
import atexit
import base64
from http.client import HTTPConnection, HTTPSConnection, HTTPException, IncompleteRead
import json
from queue import Empty, Full, LifoQueue
import secrets
from threading import Lock
import time
from urllib.parse import urlencode, urlsplit
import zlib

from cookie_state import CookieState
from http_response import PortalResponse

_pools = {}
_pools_lock = Lock()

# Short connect timeout + generous retry: under concurrent load the service's
# accept/connection handling is the bottleneck, so fail fast on a connect that
# cannot establish and retry it, instead of turning one refused connection into
# a 104 (DOWN) for the whole action.
CONNECT_TIMEOUT = 1.0
CONNECT_RETRIES = 10
CONNECT_BACKOFF = 0.2


# Randomized browser-like request headers. Without these the checker sends no
# User-Agent and Python's default "Accept-Encoding: identity", which makes its
# traffic trivially greppable. The values are purely cosmetic: the service never
# gzip-compresses responses, and the decompression in Response.iter_content is
# kept only as a safety net.
def _browser_headers():
    def user_agent():
        chrome = secrets.randbelow(32) + 100
        choice = secrets.randbelow(100)
        if choice < 45:
            return (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                "AppleWebKit/537.36 (KHTML, like Gecko) "
                f"Chrome/{chrome}.0.0.0 Safari/537.36"
            )
        if choice < 75:
            return (
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
                "AppleWebKit/537.36 (KHTML, like Gecko) "
                f"Chrome/{chrome}.0.0.0 Safari/537.36"
            )
        if choice < 90:
            firefox = secrets.randbelow(14) + 120
            return (
                f"Mozilla/5.0 (X11; Linux x86_64; rv:{firefox}.0) "
                f"Gecko/20100101 Firefox/{firefox}.0"
            )
        return (
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
            "AppleWebKit/605.1.15 (KHTML, like Gecko) "
            "Version/17.0 Safari/605.1.15"
        )

    return {
        "User-Agent": user_agent(),
        "Accept": secrets.choice(
            (
                "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
                "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                "application/json, text/plain, */*",
            )
        ),
        "Accept-Language": secrets.choice(
            (
                "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7",
                "ru,en;q=0.9,en-US;q=0.8",
                "en-US,en;q=0.9",
                "ru-RU,ru;q=0.9",
                "en-GB,en;q=0.9,ru;q=0.8",
                "ru-RU,ru;q=0.8,en-US;q=0.7,en;q=0.6",
            )
        ),
        "Accept-Encoding": "gzip, deflate",
        "Sec-Fetch-Dest": secrets.choice(("document", "empty", "none")),
        "Sec-Fetch-Mode": secrets.choice(("navigate", "cors", "no-cors", "same-origin")),
        "Sec-Fetch-Site": secrets.choice(("same-origin", "none", "same-site")),
        "Upgrade-Insecure-Requests": "1",
        "Cache-Control": "max-age=0",
    }


class ConnectionPool:
    def __init__(self, base):
        parts = urlsplit(base)
        self.factory = HTTPSConnection if parts.scheme == "https" else HTTPConnection
        self.host, self.port = parts.hostname, parts.port
        self.idle = LifoQueue(maxsize=8)

    def acquire(self):
        while True:
            try:
                connection, released = self.idle.get_nowait()
            except Empty:
                connection = self.factory(self.host, self.port, timeout=CONNECT_TIMEOUT)
                connection.response_class = PortalResponse
                return connection
            if time.monotonic() - released < 5 and connection.sock is not None:
                return connection
            connection.close()

    def release(self, connection):
        try:
            self.idle.put_nowait((connection, time.monotonic()))
        except Full:
            connection.close()

    def close(self):
        while True:
            try:
                connection, _ = self.idle.get_nowait()
            except Empty:
                return
            connection.close()


def _close_pools():
    with _pools_lock:
        for pool in _pools.values():
            pool.close()
        _pools.clear()


atexit.register(_close_pools)


class Response:
    def __init__(self, response, connection, pool):
        self.raw = response
        self.connection = connection
        self.pool = pool
        self.status_code = response.status
        self.headers = response.headers

    def __enter__(self):
        return self

    def __exit__(self, *args):
        self.close()

    def close(self):
        if self.connection is None:
            return
        connection, self.connection = self.connection, None
        reusable = (
            self.raw.isclosed()
            and self.raw.length in (None, 0)
            and not self.raw.will_close
            and connection.sock is not None
        )
        self.raw.close()
        if reusable:
            self.pool.release(connection)
        else:
            connection.close()

    def iter_content(self, size):
        encoding = ",".join(self.headers.get_all("content-encoding", [])).strip().lower()
        decompressor = (
            zlib.decompressobj(16 + zlib.MAX_WBITS)
            if encoding == "gzip"
            else zlib.decompressobj()
            if encoding == "deflate"
            else None
        )
        while chunk := self.raw.read(size):
            if decompressor is not None:
                chunk = decompressor.decompress(chunk)
                if not chunk:
                    continue
            yield chunk
        if decompressor is not None:
            tail = decompressor.flush()
            if tail:
                yield tail
        if self.raw.length not in (None, 0):
            raise IncompleteRead(b"", self.raw.length)


class Transport:
    def __init__(self, base):
        self.base = base
        with _pools_lock:
            if base not in _pools:
                _pools[base] = ConnectionPool(base)
            self.pool = _pools[base]
        self.cookies = CookieState()
        self.closed = False
        self._headers = _browser_headers()

    def fork(self):
        clone = Transport(self.base)
        clone.cookies = self.cookies.fork()
        return clone

    def close(self):
        self.closed = True
        self.cookies.clear()

    def request(
        self,
        method,
        url,
        *,
        json=None,
        data=None,
        headers=None,
        params=None,
        auth=None,
        timeout=(CONNECT_TIMEOUT, 7),
        allow_redirects=False,
        stream=True,
    ):
        assert not allow_redirects and stream
        if self.closed:
            raise HTTPException("HTTP client is closed")
        if url != self.base and not url.startswith(self.base + "/"):
            raise HTTPException("Unexpected request origin")
        headers = dict(headers or {})
        for name, value in self._headers.items():
            headers.setdefault(name, value)
        if params:
            query = urlencode([(k, v) for k, v in params.items() if v is not None], doseq=True)
            url += ("&" if "?" in url else "?") + query
        if json is not None:
            data = encode_json(json)
            headers.setdefault("Content-Type", "application/json")
        elif isinstance(data, dict):
            data = urlencode(data, doseq=True).encode()
            headers.setdefault("Content-Type", "application/x-www-form-urlencoded")
        if auth:
            credentials = (auth[0] + ":" + auth[1]).encode("latin-1")
            headers["Authorization"] = "Basic " + base64.b64encode(credentials).decode("ascii")

        if not any(name.lower() == "cookie" for name in headers):
            cookie = self.cookies.header(url)
            if cookie:
                headers["Cookie"] = cookie
        target = url[len(self.base) :] or "/"
        connection = self._connect(timeout[0])
        try:
            if connection.sock.gettimeout() != timeout[1]:
                connection.sock.settimeout(timeout[1])
            connection.request(method, target, body=data, headers=headers)
            response = connection.getresponse()
            self.cookies.receive(response, url)
            return Response(response, connection, self.pool)
        except BaseException:
            connection.close()
            raise

    def _connect(self, connect_timeout):
        for attempt in range(CONNECT_RETRIES + 1):
            connection = self.pool.acquire()
            connection.timeout = connect_timeout
            try:
                if connection.sock is None:
                    connection.connect()
                return connection
            except CONNECTION_ERRORS:
                connection.close()
                if attempt == CONNECT_RETRIES:
                    raise
                time.sleep(CONNECT_BACKOFF)


def encode_json(value):
    return json.dumps(value, allow_nan=False, ensure_ascii=False).encode("utf-8")


PROTOCOL_ERRORS = (HTTPException,)
CONNECTION_ERRORS = (OSError, TimeoutError)
