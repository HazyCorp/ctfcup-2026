
import atexit
import base64
from http.client import HTTPConnection, HTTPSConnection, HTTPException, IncompleteRead
import json
from queue import Empty, Full, LifoQueue
from threading import Lock
import time
from urllib.parse import urlencode, urlsplit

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
        while chunk := self.raw.read(size):
            yield chunk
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
