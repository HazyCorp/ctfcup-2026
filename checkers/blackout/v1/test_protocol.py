"""Fault injection at the HTTP boundary and the actual Gornilo CLI boundary."""

from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import socket
import subprocess
import sys
import threading
import unittest
from uuid import uuid4

ENTRY = Path(__file__).with_name("checker.py")
FLAG = "A" * 31 + "="
STATE = {
    "version": 1,
    "place": 1,
    "email": "test@example.test",
    "password": "secret-for-test",
    "organization_id": str(uuid4()),
    "object_id": str(uuid4()),
    "prefix": "before:",
    "suffix": ":after",
}


@contextmanager
def server(responder):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_GET(self):
            status, content, headers = responder(self)
            if isinstance(content, dict):
                content = json.dumps(content).encode()
            elif isinstance(content, str):
                content = content.encode()
            self.send_response(status)
            for name, value in headers.items():
                self.send_header(name, value)
            self.send_header("Content-Length", str(len(content)))
            self.end_headers()
            self.wfile.write(content)

        def do_POST(self):
            self.body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            self.do_GET()

    httpd = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=lambda: httpd.serve_forever(poll_interval=0.01), daemon=True)
    thread.start()
    try:
        yield f"127.0.0.1:{httpd.server_port}"
    finally:
        httpd.shutdown()
        httpd.server_close()
        thread.join()


class ProtocolTests(unittest.TestCase):
    def cli(self, host, state=None, place=1):
        return subprocess.run(
            [
                sys.executable,
                str(ENTRY),
                "get",
                host,
                json.dumps({**STATE, "place": place}) if state is None else state,
                FLAG,
                str(place),
            ],
            text=True,
            capture_output=True,
            check=False,
            timeout=10,
        )

    def responder(self, *, status=200, content=None, login_status=200):
        def respond(request):
            if request.path == "/api/auth/csrf":
                return 200, {"token": "csrf-token"}, {"Set-Cookie": "SESSION=anonymous; Path=/"}
            if request.path == "/api/auth/login":
                self.assertEqual(request.headers.get("X-CSRF-TOKEN"), "csrf-token")
                self.assertIn("SESSION=anonymous", request.headers.get("Cookie", ""))
                self.assertEqual(json.loads(request.body)["password"], STATE["password"])
                return login_status, {}, {"Set-Cookie": "SESSION=authenticated; Path=/"}
            self.assertEqual(request.headers.get("X-Organization-Id"), STATE["organization_id"])
            self.assertIn("SESSION=authenticated", request.headers.get("Cookie", ""))
            return (
                status,
                (
                    content
                    if content is not None
                    else {"restrictions": STATE["prefix"] + FLAG + STATE["suffix"]}
                ),
                {},
            )

        return respond

    def flag_document(self, place, payload):
        return {
            1: {"restrictions": payload},
            2: {"description": payload},
            3: {"steps": [{"condition": payload}]},
            # V2 also reads the detail endpoint; the same response can serve both.
            4: {"items": [{"id": STATE["object_id"], "summary": payload}], "summary": payload},
            5: payload.encode("utf-8"),
        }[place]

    def test_all_flagplaces_exact_match_and_corruption(self):
        payload = STATE["prefix"] + FLAG + STATE["suffix"]
        for place in range(1, 6):
            for label, value, code in (
                ("exact", payload, 101),
                ("wrong_flag", payload.replace(FLAG, "B" * 31 + "="), 102),
                ("prefix_removed", FLAG + STATE["suffix"], 102),
                ("suffix_removed", STATE["prefix"] + FLAG, 102),
                ("empty", "", 102),
            ):
                with self.subTest(place=place, case=label):
                    with server(self.responder(content=self.flag_document(place, value))) as host:
                        result = self.cli(host, place=place)
                    self.assertEqual(result.returncode, code, result.stdout)
                    self.assertNotIn(FLAG, result.stdout + result.stderr)
                    self.assertNotIn(STATE["password"], result.stdout + result.stderr)

    def test_all_flagplaces_missing_object_and_account(self):
        for place in range(1, 6):
            for status in (401, 403, 404):
                with self.subTest(place=place, status=status):
                    with server(self.responder(status=status)) as host:
                        self.assertEqual(self.cli(host, place=place).returncode, 102)
            with self.subTest(place=place, account="missing"):
                with server(self.responder(login_status=401)) as host:
                    self.assertEqual(self.cli(host, place=place).returncode, 102)

    def test_missing_flag_fields_are_corrupt(self):
        for place, doc in (
            (1, {}),
            (2, {}),
            (3, {"steps": []}),
            (3, {"steps": [{}]}),
            (3, {"steps": None}),
            (4, {"items": [{"id": STATE["object_id"]}]}),
        ):
            with self.subTest(place=place, document=doc):
                with server(self.responder(content=doc)) as host:
                    self.assertEqual(self.cli(host, place=place).returncode, 102)

    def test_session_rotation_and_gornilo_private_envelope(self):
        envelope = json.dumps(
            {"public_flag_id": "public-object", "private_content": json.dumps(STATE)}
        )
        with server(self.responder()) as host:
            result = self.cli(host, envelope)
        self.assertEqual(result.returncode, 101, result.stdout)
        self.assertEqual(result.stdout, "")
        self.assertNotIn(STATE["password"], result.stderr)

    def test_wrong_flag_is_corrupt(self):
        with server(self.responder(content={"restrictions": "wrong"})) as host:
            result = self.cli(host)
        self.assertEqual(result.returncode, 102)
        self.assertNotIn(FLAG, result.stdout + result.stderr)

    def test_missing_object_is_corrupt(self):
        with server(self.responder(status=404)) as host:
            self.assertEqual(self.cli(host).returncode, 102)

    def test_lost_account_is_corrupt(self):
        with server(self.responder(login_status=401)) as host:
            self.assertEqual(self.cli(host).returncode, 102)

    def test_http_failure_is_mumble(self):
        with server(self.responder(status=503)) as host:
            self.assertEqual(self.cli(host).returncode, 103)

    def test_malformed_json_is_mumble(self):
        with server(self.responder(content="not-json")) as host:
            self.assertEqual(self.cli(host).returncode, 103)

    def test_wrong_response_shape_is_mumble(self):
        with server(self.responder(content="[]")) as host:
            self.assertEqual(self.cli(host).returncode, 103)

    def test_binary_corruption_of_file_is_corrupt(self):
        with server(self.responder(content=b"\xff\x00\xfe")) as host:
            self.assertEqual(self.cli(host, place=5).returncode, 102)

    def test_missing_shift_in_list_is_corrupt(self):
        with server(self.responder(content={"items": []})) as host:
            self.assertEqual(self.cli(host, place=4).returncode, 102)

    def test_redirect_is_not_followed(self):
        calls = []

        def redirect(request):
            calls.append(request.path)
            return 302, "", {"Location": "/redirect-target"}

        with server(redirect) as host:
            self.assertEqual(self.cli(host).returncode, 103)
        self.assertEqual(calls, ["/api/auth/csrf"])

    def test_invalid_state_is_checker_error(self):
        self.assertEqual(self.cli("127.0.0.1:1", "{}").returncode, 110)

    def test_connection_refused_is_down(self):
        # Reserve a port without listening, so no other test can claim it.
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            self.assertEqual(self.cli(f"127.0.0.1:{sock.getsockname()[1]}").returncode, 104)


if __name__ == "__main__":
    unittest.main()
