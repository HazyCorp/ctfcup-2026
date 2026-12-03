#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
exec curl -fsS --connect-timeout 2 --max-time 8 http://127.0.0.1:8080/health/ready
