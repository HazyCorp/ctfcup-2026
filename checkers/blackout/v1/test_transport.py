"""Wire-level regression tests for keepalive, forks and truncated responses."""

from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import threading
import unittest

from transport import Transport, PROTOCOL_ERRORS


@contextmanager
def server():
    calls = []

    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *args):
            pass

        def do_GET(self):
            calls.append((self.path, self.client_address, self.headers.get("Cookie")))
            self.send_response(200)
            if self.path == "/stream":
                self.send_header("Transfer-Encoding", "chunked")
                self.end_headers()
                self.wfile.write(b"9\r\ndata: 1\n\n\r\n")
                self.wfile.flush()
                # Deliberately leave this event stream open.
                return
            if self.path in ("/one", "/two"):
                self.send_header("Set-Cookie", "SESSION=" + self.path[1:] + "; Path=/")
            self.send_header("Content-Length", "10" if self.path == "/truncated" else "2")
            self.end_headers()
            self.wfile.write(b"{}")
            self.wfile.flush()
            if self.path == "/truncated":
                self.close_connection = True

    httpd = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=httpd.serve_forever, kwargs={"poll_interval": 0.01})
    thread.start()
    try:
        yield "http://127.0.0.1:" + str(httpd.server_port), calls
    finally:
        httpd.shutdown()
        httpd.server_close()
        thread.join()


class TransportTests(unittest.TestCase):
    def test_forks_share_connections_but_keep_independent_cookies(self):
        with server() as (base, calls):
            parent = Transport(base)

            def get(client, path):
                with client.request("GET", base + path) as response:
                    self.assertEqual(b"".join(response.iter_content(1024)), b"{}")

            get(parent, "/one")
            child = parent.fork()
            get(child, "/two")
            get(parent, "/parent")
            get(child, "/child")
            self.assertEqual(len({row[1] for row in calls}), 1)
            self.assertEqual(calls[-2][2], "SESSION=one")
            self.assertEqual(calls[-1][2], "SESSION=two")
            child.close()
            get(parent, "/still-alive")
            self.assertEqual(calls[-1][2], "SESSION=one")
            parent.close()

    def test_truncation_is_an_error_and_is_not_replayed(self):
        with server() as (base, calls):
            client = Transport(base)
            with self.assertRaises(PROTOCOL_ERRORS):
                with client.request("GET", base + "/truncated") as response:
                    list(response.iter_content(1024))
            self.assertEqual(len(calls), 1)
            with client.request("GET", base + "/next") as response:
                self.assertEqual(b"".join(response.iter_content(1024)), b"{}")
            self.assertNotEqual(calls[0][1], calls[1][1])
            client.close()

    def test_first_event_does_not_wait_for_stream_completion(self):
        with server() as (base, calls):
            client = Transport(base)
            with client.request("GET", base + "/stream", timeout=(1, 1)) as response:
                content = bytearray()
                for chunk in response.iter_content(1):
                    content.extend(chunk)
                    if content.endswith(b"\n\n"):
                        break
                self.assertEqual(content, b"data: 1\n\n")
            with client.request("GET", base + "/next") as response:
                self.assertEqual(b"".join(response.iter_content(1024)), b"{}")
            self.assertNotEqual(calls[0][1], calls[1][1])
            client.close()


if __name__ == "__main__":
    unittest.main()
