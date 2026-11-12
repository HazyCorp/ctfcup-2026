#!/usr/bin/env python3
"""Attack runner for the example service — template for CTF players.

Reads the public flag ids of a service from the checksystem, runs the version's
exploit against every team, and submits the stolen flags. Standard library only.

  attack.py --version v1 --service 3 \
            --url http://10.10.10.10/ --token <OUR_TEAM_TOKEN>

The token is this team's token (the checksystem hands it out). --url is the
scoreboard base url. /flag_ids needs the token; PUT /flags needs it too.
Env vars CS_URL and CS_TOKEN are used if the flags are omitted.
"""
import argparse
import importlib.util
import json
import os
import sys
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))


def load_exploit(version):
    path = os.path.join(HERE, version, "exploit.py")
    spec = importlib.util.spec_from_file_location(f"exploit_{version}", path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def http(method, url, token=None, body=None):
    data = json.dumps(body).encode() if body is not None else None
    r = urllib.request.Request(url, data=data, method=method)
    if token:
        r.add_header("X-Team-Token", token)
    if data is not None:
        r.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(r, timeout=15) as resp:
            return resp.status, json.loads(resp.read())
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read())
        except Exception:
            return e.code, None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--version", required=True, help="v1 | v2 | v3 | v4")
    ap.add_argument("--service", required=True, help="service id in the checksystem")
    ap.add_argument("--url", default=os.environ.get("CS_URL"), help="scoreboard base url")
    ap.add_argument("--token", default=os.environ.get("CS_TOKEN"), help="our team token")
    ap.add_argument("--no-submit", action="store_true", help="only steal, do not submit")
    args = ap.parse_args()
    if not args.url or not args.token:
        ap.error("need --url and --token (or CS_URL / CS_TOKEN)")

    exploit = load_exploit(args.version)
    base = args.url.rstrip("/")

    code, data = http("GET", f"{base}/flag_ids?service={args.service}", token=args.token)
    if code != 200 or not isinstance(data, dict) or "flag_ids" not in data:
        print(f"/flag_ids failed: {code} {data}", file=sys.stderr)
        return 1

    flags = []
    for team_id, entry in sorted(data["flag_ids"].items(), key=lambda kv: int(kv[0])):
        host = entry.get("host")
        ids = entry.get("flag_ids") or []
        if not host or not ids:
            continue
        got = 0
        for public_id in ids:
            try:
                for flag in exploit.steal(host, public_id):
                    flags.append(flag)
                    got += 1
            except Exception as e:
                print(f"team {team_id} {host} id {public_id}: {e}", file=sys.stderr)
        print(f"team {team_id} ({host}): {got} flag(s)")

    flags = list(dict.fromkeys(flags))  # de-dup, keep order
    print(f"stole {len(flags)} flag(s) total")
    if args.no_submit or not flags:
        return 0

    code, res = http("PUT", f"{base}/flags", token=args.token, body=flags)
    accepted = sum(1 for r in (res or []) if r.get("status"))
    print(f"submitted {len(flags)}, accepted {accepted}")
    for r in (res or []):
        if not r.get("status"):
            print(f"  rejected: {r.get('msg')}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
