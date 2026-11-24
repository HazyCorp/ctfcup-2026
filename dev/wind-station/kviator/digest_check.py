#!/usr/bin/env python3
# Dev-side verification for kviator (services/wind-station/v4/kviator).
# 1) Python port of the C++ digest() must be bit-identical.
# 2) A permutation of the victim key bytes must collide (planted weak-hash behavior).
# 3) No accidental collisions across a few thousand realistic keys.
# Run kviator first, e.g.:  docker run -d --rm -p 16380:8080 kviator-v4-test
import http.client
import random
import string
import sys

BASE = ("127.0.0.1", 16380)
ALNUM = string.ascii_lowercase + string.digits


MASK = 0xFFFFFFFF


def fmix(x: int) -> int:
    x = (x ^ (x >> 16)) & MASK
    x = (x * 0x7FEB352D) & MASK
    x = (x ^ (x >> 15)) & MASK
    x = (x * 0x846CA68B) & MASK
    x = (x ^ (x >> 16)) & MASK
    return x


TAB = [fmix((c + 0x9E3779B1) & MASK) for c in range(256)]


def digest(key: bytes) -> int:
    a = 0
    m = 1
    for c in key:
        t = TAB[c]
        a = (a + t) & MASK
        m = (m * (t | 1)) & MASK
    h = (a + fmix(m)) & MASK
    h ^= (len(key) * 0x27D4EB2D) & MASK
    return fmix(h) or 1


def kv(method: str, key: str, value: bytes = b"", ttl=None):
    host, port = BASE
    path = "/kv" if method != "POSTNX" else "/kv/nx"
    q = f"?key={key}"
    if ttl is not None:
        q += f"&ttl={ttl}"
    conn = http.client.HTTPConnection(host, port, timeout=5)
    m = "POST" if method == "POSTNX" else method
    body = value if m in ("PUT", "POST") else None
    conn.request(m, path + q, body=body)
    r = conn.getresponse()
    data = r.read()
    conn.close()
    return r.status, data


def rand_key(rnd):
    user = "u_" + "".join(rnd.choice("0123456789abcdef") for _ in range(10))
    room = "r_" + "".join(rnd.choice(ALNUM) for _ in range(12)).lower()
    return f"snapshot:{user}:{room}", user, room


def main():
    rnd = random.Random(20261130)
    fails = 0

    # 1+2) permutation collisions must hold, exactly like digest() in C++
    for i in range(100):
        vkey, vuser, vroom = rand_key(rnd)
        body = vuser + vroom
        chars = list(body)
        rnd.shuffle(chars)
        split = rnd.randint(3, max(3, len(chars) - 4))
        auser = "".join(chars[:split])
        aroom = "".join(chars[split:])
        akey = f"snapshot:{auser}:{aroom}"
        if digest(vkey.encode()) != digest(akey.encode()):
            print(f"FAIL digest mismatch on permutation #{i}")
            fails += 1
        status, _ = kv("DELETE", vkey)
        status, _ = kv("PUT", vkey, b"victim-value")
        status, got = kv("GET", akey)
        if status != 200 or got != b"victim-value":
            print(f"FAIL collision read #{i}: {status} {got[:40]!r}")
            fails += 1

    # 3) accidental-collision regression: every key must read its own value.
    # Realistic checker-shaped keys: constant length (36), only byte multisets differ.
    keys = []
    for i in range(2000):
        vkey, _, _ = rand_key(rnd)
        keys.append(vkey)
        kv("PUT", vkey, vkey.encode())
    bad = 0
    for vkey in keys:
        status, got = kv("GET", vkey)
        if status != 200 or got != vkey.encode():
            bad += 1
    if bad:
        print(f"FAIL accidental collisions: {bad}/2000")
        fails += 1
    else:
        print("ok: 2000 realistic keys, every read returned its own value")

    print("digest_check:", "FAILED" if fails else "PASS")
    return 1 if fails else 0


if __name__ == "__main__":
    sys.exit(main())
