#!/usr/bin/env python3
"""Test checker for the infrastructure: the "service" is sshd of the team vm, flags are not stored.

check — connects to <host>:22 and expects the ssh banner, put/get always succeed.
Usage (by the checksystem): checker.py info | check <host> | put|get <host> <id> <flag> <vuln>
"""

import socket
import sys

OK, CORRUPT, MUMBLE, DOWN, CHECKER_ERROR = 101, 102, 103, 104, 110


def check(host):
    try:
        with socket.create_connection((host, 22), timeout=5) as sock:
            banner = sock.recv(64)
    except OSError as e:
        print("Can't connect to the service")  # stdout is shown to the team
        print(f"{host}:22: {e}", file=sys.stderr)
        return DOWN
    if not banner.startswith(b"SSH-"):
        print("Unexpected answer")
        return MUMBLE
    return OK


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else ""
    if mode == "info":
        print("vulns: 1")
        print("public_flag_description: test service, it doesn't store flags")
        return OK
    if mode == "check":
        return check(sys.argv[2])
    if mode in ("put", "get"):
        return OK
    print(f"unknown mode {mode!r}", file=sys.stderr)
    return CHECKER_ERROR


if __name__ == "__main__":
    sys.exit(main())
