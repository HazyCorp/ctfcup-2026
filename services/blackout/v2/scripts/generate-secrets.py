#!/usr/bin/env python3
"""Prepare deployment secrets; optionally rotate OIDC keys, retaining public keys."""

import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import time


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument(
    "--directory", type=Path, default=Path(__file__).resolve().parents[1] / ".secrets"
)
parser.add_argument("--rotate-oidc", action="store_true")


args = parser.parse_args()
os.umask(0o077)


root = args.directory
root.mkdir(exist_ok=True, parents=True, mode=0o700)


def atomic(path, data):
    fd, name = tempfile.mkstemp(prefix=".prepare-", dir=root)

    try:
        with os.fdopen(fd, "wb") as f:
            f.write(data)
            f.flush()
            os.fsync(f.fileno())

        os.replace(name, path)
    finally:
        if os.path.exists(name):
            os.unlink(name)


for name in (
    "postgres-password",
    "api-password",
    "jobs-password",
    "file-key",
    "metrics-token",
    "demo-password",
):
    path = root / name

    if not path.exists():
        atomic(path, secrets.token_hex(32).encode())


key = root / "oidc-key"
ring_file = root / "oidc-retired.json"
ring = json.loads(ring_file.read_text()) if ring_file.exists() else []
ring = [r for r in ring if r["retire_after"] > time.time()]


if args.rotate_oidc and (root / "oidc-jwks").exists():
    old = json.loads((root / "oidc-jwks").read_text())["keys"][0]
    ring.append({"jwk": old, "retire_after": int(time.time()) + 172800})


if args.rotate_oidc or not key.exists():
    pem = subprocess.check_output(
        ["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048"],
        stderr=subprocess.DEVNULL,
    )
    atomic(key, pem)


modulus = (
    subprocess.check_output(
        ["openssl", "rsa", "-in", str(key), "-noout", "-modulus"], stderr=subprocess.DEVNULL
    )
    .decode()
    .strip()
    .split("=", 1)[1]
)
raw = bytes.fromhex(modulus)
n = base64.urlsafe_b64encode(raw).decode().rstrip("=")

previous = (
    json.loads((root / "oidc-jwks").read_text())["keys"][0] if (root / "oidc-jwks").exists() else {}
)
kid = previous.get("kid") if previous.get("n") == n else hashlib.sha256(raw).hexdigest()[:24]

jwk = {"kty": "RSA", "use": "sig", "alg": "RS256", "kid": kid, "n": n, "e": "AQAB"}

atomic(ring_file, json.dumps(ring).encode())
atomic(
    root / "oidc-jwks",
    json.dumps({"keys": [jwk] + [r["jwk"] for r in ring if r["jwk"]["n"] != n]}).encode(),
)

print("Deployment secrets ready; private values were not printed.")
