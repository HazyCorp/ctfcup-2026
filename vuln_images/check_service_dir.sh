#!/usr/bin/env bash
# Guard: refuse to build a service image that would leak checker/exploit/flag
# material to the teams. The image ships the service source (services/<svc>/...)
# to /home/<svc>/ ON PURPOSE (teams run and patch the service), so this only
# rejects things that must NEVER be in a service dir: checkers, exploits/sploits,
# writeups, flags, local caches/state. Used by image.pkr.hcl (shell-local, before
# the upload) and runnable by hand / in CI:  ./check_service_dir.sh <service-dir>
set -u

dir="${1:?usage: check_service_dir.sh <service-dir>}"
[ -d "$dir" ] || { echo "check_service_dir: no such directory: $dir" >&2; exit 2; }

fail=0

echo "check_service_dir: scanning $dir"

# 1) forbidden file / directory names: tooling, caches, vcs, local db/state
bad_paths=$(find "$dir" \( \
       -iname '*checker*' -o -iname '*exploit*' -o -iname '*sploit*' \
    -o -iname '*writeup*'  -o -iname '*solution*' \
    -o -name  '__pycache__' -o -name '.git' -o -name '*.pyc' \
    -o -name  '*.db' -o -name '*.sqlite' -o -name '*.sqlite3' \
  \) -print 2>/dev/null)
if [ -n "$bad_paths" ]; then
  echo "$bad_paths" | while IFS= read -r p; do echo "REJECT: forbidden path: $p" >&2; done
  fail=1
fi

# 2) forbidden content: real or test flags, checker/exploit markers
#    flag format is TEAM%03d_ + 22 [A-Z0-9] (see ansible/cs ... Flag.pm)
if hits=$(grep -rIlE 'TEAM[0-9]{3}_[A-Z0-9]{22}' "$dir" 2>/dev/null) && [ -n "$hits" ]; then
  echo "$hits" | while IFS= read -r f; do echo "REJECT: flag-like string in $f" >&2; done
  fail=1
fi
for pat in 'public_flag_id' 'import gornilo' 'checklib'; do
  if hits=$(grep -rIlF "$pat" "$dir" 2>/dev/null) && [ -n "$hits" ]; then
    echo "$hits" | while IFS= read -r f; do echo "REJECT: checker marker '$pat' in $f" >&2; done
    fail=1
  fi
done

if [ "$fail" -ne 0 ]; then
  echo "check_service_dir: $dir contains material that must not ship to teams (see REJECT above)" >&2
  exit 1
fi
echo "check_service_dir: ok, no checker/exploit/flag material in $dir"
