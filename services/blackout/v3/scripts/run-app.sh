#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
if [ -n "${PORTAL_CRYPTO_JAR:-}" ]; then
    exec java -cp "${PORTAL_JAR:-target/portal.jar}:${PORTAL_CRYPTO_JAR}" portal.main "$@"
fi
exec java -jar "${PORTAL_JAR:-target/portal.jar}" "$@"
