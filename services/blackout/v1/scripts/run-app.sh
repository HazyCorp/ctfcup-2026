#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
exec java -jar "${PORTAL_JAR:-target/portal.jar}" "$@"
