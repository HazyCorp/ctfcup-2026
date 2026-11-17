"""HTTP headers without the email/MIME parser; stdlib handles body framing."""

from http.client import HTTPException, HTTPMessage, HTTPResponse, LineTooLong, UnknownProtocol
import re

FIELD_NAME = re.compile(r"[!#$%&'*+.^_`|~0-9A-Za-z-]+\Z")


def read_headers(stream):
    headers = HTTPMessage()
    fields = []
    for _ in range(100):
        line = stream.readline(65537)
        if len(line) > 65536:
            raise LineTooLong("header line")
        if line in (b"\r\n", b"\n", b""):
            for name, value in fields:
                headers.set_raw(name, value)
            return headers
        line = line.decode("iso-8859-1").rstrip("\r\n")
        if any(char in line for char in ("\r", "\n", "\0")):
            raise HTTPException("Invalid response header")
        if line.startswith((" ", "\t")) and fields:
            name, value = fields[-1]
            fields[-1] = name, value + "\r\n" + line
            continue
        name, separator, value = line.partition(":")
        if not separator or not FIELD_NAME.fullmatch(name):
            raise HTTPException("Invalid response header")
        fields.append((name, value.lstrip(" \t")))
    raise HTTPException("Too many response headers")


class PortalResponse(HTTPResponse):
    def begin(self):
        if self.headers is not None:
            return

        # Match HTTPResponse's framing rules. Only header parsing is different;
        # reads, chunk decoding, incomplete-body detection and socket ownership
        # continue to use the standard library implementation.
        for _ in range(20):
            version, status, reason = self._read_status()
            headers = read_headers(self.fp)
            if status != 100:
                break
        else:
            raise HTTPException("Too many interim responses")

        self.code = self.status = status
        self.reason = reason.strip()
        if version in ("HTTP/1.0", "HTTP/0.9"):
            self.version = 10
        elif version.startswith("HTTP/1."):
            self.version = 11
        else:
            raise UnknownProtocol(version)
        self.headers = self.msg = headers

        encoding = ",".join(headers.get_all("transfer-encoding", [])).lower()
        if encoding not in ("", "chunked"):
            raise HTTPException("Unsupported response encoding")
        self.chunked = encoding == "chunked"
        self.chunk_left = None
        self.will_close = self._check_close()

        lengths = [value.strip() for value in headers.get_all("content-length", [])]
        if len(set(lengths)) > 1:
            raise HTTPException("Conflicting response lengths")
        self.length = None
        if lengths and not self.chunked:
            if not re.fullmatch(r"[0-9]+", lengths[0]):
                raise HTTPException("Invalid response length")
            self.length = int(lengths[0])
        if status in (204, 304) or 100 <= status < 200 or self._method == "HEAD":
            self.length = 0
        if not self.will_close and not self.chunked and self.length is None:
            self.will_close = True
