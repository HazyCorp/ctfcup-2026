#!/bin/sh
set -eu

# The API shares only the socket directory, never the administrator credential.
# Require SCRAM on both local and TCP connections, including existing volumes.
mkdir -p /run/blackout-pg /run/blackout-admin
chown postgres:postgres /run/blackout-pg /run/blackout-admin
chmod 755 /run/blackout-pg
chmod 700 /run/blackout-admin

umask 077
password=$(sed 's/\\/\\\\/g; s/:/\\:/g' "$POSTGRES_PASSWORD_FILE")
printf '*:*:*:%s:%s\n' "${POSTGRES_USER:-postgres}" "$password" > "$PGPASSFILE"
chown postgres:postgres "$PGPASSFILE"
unset password

exec /usr/local/bin/docker-entrypoint.sh "$@"
