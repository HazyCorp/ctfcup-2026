#!/usr/bin/env python3
"""v3 SOCIAL hardening regression test.

Flag #3 could be reached by fabricating mutual friendship, either by
self-accepting an invite the attacker sent themselves (ACCEPT_INVITE
with the attacker as to_uid) or by forging an invite in the victim's
name (SEND_INVITE with the victim as from_uid). Both handlers now
independently re-validate the caller's session token against AUTH
(SEND_INVITE -> from_uid, ACCEPT_INVITE -> to_uid), so a single
RPC-capable actor can no longer fabricate consent unilaterally (see
services/social/main.cpp). What remains is the one-sided REVOKE_FRIEND
cache invalidation, bounded by a short TTL and only reachable between
two users who genuinely became friends.

This script verifies both things: the forged-invite/self-accept paths
now fail, and the bounded cache window still exists for a real
accept/revoke pair.

Usage:
    v3_toctou_cache_chain.py --base-url http://127.0.0.1:8080 \
        --social-host social --social-port 9002 \
        --secret <cluster secret>
"""
import argparse
import os
import random
import string
import struct
import sys
import time

import requests

sys.path.insert(0, os.path.dirname(__file__))
from rpc_proto import SERVICE_SOCIAL, rpc_call  # noqa: E402


def rand_user():
    s = "".join(random.choices(string.ascii_lowercase + string.digits, k=10))
    return f"v3_{s}", f"pw_{s}"


def register_login(base_url):
    s = requests.Session()
    username, password = rand_user()
    r = s.post(f"{base_url}/register", json={"username": username, "password": password}, timeout=10)
    r.raise_for_status()
    uid = r.json()["user_id"]
    r = s.post(f"{base_url}/login", json={"username": username, "password": password}, timeout=10)
    r.raise_for_status()
    return s, username, uid


def check_forged_accept_is_blocked(base_url, social_host, social_port, secret):
    attacker_s, attacker_user, attacker_uid = register_login(base_url)
    victim_s, victim_user, victim_uid = register_login(base_url)
    attacker_tok = (attacker_s.cookies.get("session") or "").encode()[:36].ljust(36, b"\x00")
    victim_s.post(f"{base_url}/profile/me", json={"about": "should-not-leak"}, timeout=10).raise_for_status()

    # 1. invite forged in the victim's name: the attacker's token does not
    #    resolve to from_uid, so SOCIAL must reject it.
    req = struct.pack("<QQ", victim_uid, attacker_uid) + attacker_tok
    _, resp = rpc_call(social_host, social_port, secret, SERVICE_SOCIAL, 1, req)
    forged_invite = resp[0]

    # 2. a legitimate invite in the attacker's own name is allowed.
    req = struct.pack("<QQ", attacker_uid, victim_uid) + attacker_tok
    _, resp = rpc_call(social_host, social_port, secret, SERVICE_SOCIAL, 1, req)
    legit_invite = resp[0]

    # 3. the attacker cannot accept on the victim's behalf (no victim token).
    req = struct.pack("<QQ", attacker_uid, victim_uid) + attacker_tok
    _, resp = rpc_call(social_host, social_port, secret, SERVICE_SOCIAL, 2, req)
    accept_status = resp[0]

    # 4. the victim's profile must stay hidden.
    req = struct.pack("<QQ", attacker_uid, victim_uid)
    _, resp = rpc_call(social_host, social_port, secret, SERVICE_SOCIAL, 7, req)
    profile_status = resp[0]

    if forged_invite == 0 or legit_invite != 0 or accept_status == 0 or profile_status == 0:
        print(f"[-] consent not enforced (forged_invite={forged_invite}, "
              f"legit_invite={legit_invite}, accept={accept_status}, profile={profile_status})",
              file=sys.stderr)
        return False
    print("[+] consent enforced: forged invite rejected, self-accept rejected, profile denied")
    return True


def check_bounded_cache_window(base_url):
    a_s, a_user, _ = register_login(base_url)
    b_s, b_user, _ = register_login(base_url)
    a_s.post(f"{base_url}/profile/me", json={"about": "FLAG{v3_cache_window_test}"}, timeout=10).raise_for_status()

    a_s.post(f"{base_url}/friends/invite", json={"username": b_user}, timeout=10).raise_for_status()
    r = b_s.post(f"{base_url}/friends/accept", json={"username": a_user}, timeout=10)
    r.raise_for_status()

    a_s.post(f"{base_url}/friends/revoke", json={"username": b_user}, timeout=10).raise_for_status()

    r = b_s.get(f"{base_url}/profile/{a_user}", timeout=10)
    if r.status_code != 200:
        print(f"[-] expected the revoked side to still see the profile immediately after revoke "
              f"(bounded window), got {r.status_code}", file=sys.stderr)
        return False
    print("[+] immediately after a genuine revoke, the revoked (other) side still sees the "
          "profile -- the one-sided invalidation bug is real")

    print("[*] waiting for the cache TTL to expire...")
    time.sleep(31)

    r = b_s.get(f"{base_url}/profile/{a_user}", timeout=10)
    if r.status_code == 200:
        print("[-] profile still visible after the TTL window -- cache never expired", file=sys.stderr)
        return False
    print(f"[+] after the TTL window, access is correctly denied ({r.status_code}) -- the "
          "staleness is bounded, not permanent")
    return True


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base-url", default="http://127.0.0.1:8080")
    ap.add_argument("--social-host", default="social")
    ap.add_argument("--social-port", type=int, default=9002)
    ap.add_argument("--secret", required=True)
    ap.add_argument("--skip-ttl-wait", action="store_true", help="skip the 31s bounded-window check")
    args = ap.parse_args()
    secret = args.secret.encode()

    ok = check_forged_accept_is_blocked(args.base_url, args.social_host, args.social_port, secret)
    if not args.skip_ttl_wait:
        ok = check_bounded_cache_window(args.base_url) and ok

    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
