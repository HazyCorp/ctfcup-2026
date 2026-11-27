#!/usr/bin/env bash
# Self-test wind-station v2 against a running instance on HOST:8080.
#
# Proves that:
#   - info/check pass a healthy service (exit 101);
#   - for every vuln (1..3) two chained put calls grow the flag_id chain,
#     get verifies both flags, and the matching exploit steals both of them
#     knowing only the public part of the second round's flag_id.
#
# The service must already be up (the workflow does `docker compose up -d`).
# Used by .github/workflows/selftest.yml. No -e: the checker signals success
# with exit code 101, which is non-zero on purpose.
set -uo pipefail

HOST="${HOST:-127.0.0.1}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CHECKER="$ROOT/checkers/wind-station/v2/checker.py"

OK=101
[ -f "$CHECKER" ] || { echo "FAIL (wind-station v2): no checker at $CHECKER" >&2; exit 1; }

ok()   { echo "  ok: $1"; }
fail() { echo "FAIL (wind-station v2): $1" >&2; exit 1; }

newflag() { printf 'TEAM001_%s' "$(LC_ALL=C tr -dc 'A-Z0-9' </dev/urandom | head -c 22)"; }

public_of() {
    python3 -c 'import json,sys; print(json.loads(sys.argv[1])["public_flag_id"])' "$1"
}

python3 "$CHECKER" info >/dev/null; [ $? -eq $OK ] || fail "info exit != 101"
ok "info"

python3 "$CHECKER" check "$HOST" >/dev/null; [ $? -eq $OK ] || fail "check exit != 101"
ok "check"

for v in 1 2 3; do
    exploit="$ROOT/sploits/wind-station/v2/exploit_v$v.py"
    [ -f "$exploit" ] || fail "no exploit for vuln $v at $exploit"

    f1="$(newflag)"
    f2="$(newflag)"

    out1="$(python3 "$CHECKER" put "$HOST" placeholder "$f1" "$v")"
    [ $? -eq $OK ] || fail "put #1 (vuln $v) exit != 101"
    [ -n "$out1" ] || fail "put #1 (vuln $v) produced no flag_id"

    out2="$(python3 "$CHECKER" put "$HOST" "$out1" "$f2" "$v")"
    [ $? -eq $OK ] || fail "chained put #2 (vuln $v) exit != 101"

    public="$(public_of "$out2")" || fail "put stdout is not the expected JSON (vuln $v): $out2"

    python3 "$CHECKER" get "$HOST" "$out2" "$f1" "$v" >/dev/null
    [ $? -eq $OK ] || fail "get flag 1 (vuln $v) exit != 101"

    python3 "$CHECKER" get "$HOST" "$out2" "$f2" "$v" >/dev/null
    [ $? -eq $OK ] || fail "get flag 2 (vuln $v) exit != 101"

    stolen="$(python3 "$exploit" "$HOST" "$public")"
    if ! printf '%s\n' "$stolen" | grep -qxF "$f1"; then
        fail "exploit $v did not steal flag 1 (public_flag_id=$public, got: ${stolen:-<nothing>})"
    fi
    if ! printf '%s\n' "$stolen" | grep -qxF "$f2"; then
        fail "exploit $v did not steal flag 2 (public_flag_id=$public, got: ${stolen:-<nothing>})"
    fi
    ok "vuln $v: chained puts, gets, both flags stolen"
done

echo "PASS: wind-station v2 — checker returns 101 and all three exploits steal the flags"
