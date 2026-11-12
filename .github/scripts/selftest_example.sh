#!/usr/bin/env bash
# Self-test one version of the example service.
#
# Proves, against a running instance on HOST:8080, that:
#   - the checker passes a healthy service: info/check/put/get all exit 101;
#   - the matching exploit actually steals the planted flag from /flag_ids data.
#
# The service must already be up (the workflow does `docker compose up -d`).
# Used by .github/workflows/selftest.yml. No -e: the checker signals success
# with exit code 101, which is non-zero on purpose.
set -uo pipefail

VER="${1:?usage: selftest_example.sh <v1|v2|v3|v4>}"
HOST="${HOST:-127.0.0.1}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CHECKER="$ROOT/checkers/example/$VER/checker.py"
EXPLOIT="$ROOT/sploits/example/$VER/exploit.py"

OK=101
[ -f "$CHECKER" ] || { echo "FAIL ($VER): no checker at $CHECKER" >&2; exit 1; }
[ -f "$EXPLOIT" ] || { echo "FAIL ($VER): no exploit at $EXPLOIT" >&2; exit 1; }

ok()   { echo "  ok: $1"; }
fail() { echo "FAIL ($VER): $1" >&2; exit 1; }

# info -> 101
python3 "$CHECKER" info >/dev/null; [ $? -eq $OK ] || fail "info exit != 101"
ok "info"

# check (healthy service) -> 101
python3 "$CHECKER" check "$HOST" >/dev/null; [ $? -eq $OK ] || fail "check exit != 101"
ok "check"

# put -> 101; stdout is the flag_id JSON handed back to get. flag_id arg is unused
# by put, so any placeholder works. The flag is a plausible, format-valid string.
flag="TEAM001_$(tr -dc 'A-Z0-9' </dev/urandom | head -c 32)"
out="$(python3 "$CHECKER" put "$HOST" placeholder "$flag" 1)"; [ $? -eq $OK ] || fail "put exit != 101"
[ -n "$out" ] || fail "put produced no flag_id on stdout"
ok "put ($flag)"

# get with that same flag_id -> 101
python3 "$CHECKER" get "$HOST" "$out" "$flag" 1 >/dev/null; [ $? -eq $OK ] || fail "get exit != 101"
ok "get"

# exploit: recover the flag knowing only the public flag id from /flag_ids
public="$(python3 -c 'import json,sys; print(json.loads(sys.argv[1])["public_flag_id"])' "$out")" \
  || fail "put stdout is not the expected JSON: $out"
stolen="$(python3 "$EXPLOIT" "$HOST" "$public")"
if ! printf '%s\n' "$stolen" | grep -qxF "$flag"; then
    fail "exploit did not steal the flag (public_flag_id=$public, got: ${stolen:-<nothing>})"
fi
ok "exploit stole the flag"

echo "PASS: example $VER — checker returns 101 and the exploit steals the flag"
