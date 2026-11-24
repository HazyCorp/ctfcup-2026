#!/usr/bin/env bash
# Build a stripped linux/amd64 .so for the wind-station backend and drop it into
# the service dir. Team VMs are DigitalOcean amd64 and the api container is
# pinned to linux/amd64, so one arch is enough. The service ships only the
# binary (services/ is copied to team VMs as-is) — NEVER put C sources there.
set -euo pipefail
cd "$(dirname "$0")"

OUT=../../../services/wind-station/v1/backend/lib
mkdir -p "$OUT"

docker run --rm --platform linux/amd64 -v "$PWD":/src -w /src gcc:13-bookworm \
    sh -c 'gcc -O2 -std=c11 -shared -fPIC -fvisibility=hidden -Wall -s -o libwsauth_x86_64.so authhash.c'

mv -f libwsauth_x86_64.so "$OUT/libwsauth_x86_64.so"
file "$OUT/libwsauth_x86_64.so"
