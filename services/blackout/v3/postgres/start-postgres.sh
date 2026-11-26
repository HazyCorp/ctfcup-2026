#!/bin/sh
set -eu
umask 077

# Compose file secrets can be 0600 and owned by a host UID. Read them before
# the official entrypoint drops privileges. Only the socket directory is shared.
admin=/run/blackout-admin
mkdir -p /run/blackout-pg "$admin"
chown postgres:postgres /run/blackout-pg
chmod 755 /run/blackout-pg
chown root:postgres "$admin"
chmod 750 "$admin"

for name in postgres-password api-password jobs-password attachment-wrap-key metrics-token demo-password; do
    source=/run/secrets/$name
    if [ "$name" = postgres-password ]; then source=$POSTGRES_PASSWORD_FILE; fi
    value=$(cat "$source")
    case "$value" in
        ''|*'
'*) echo "Missing or multiline deployment secret: $name" >&2; exit 1 ;;
    esac
    printf '%s' "$value" > "$admin/$name"
    chown root:postgres "$admin/$name"
    chmod 440 "$admin/$name"
done
unset value
export POSTGRES_PASSWORD_FILE="$admin/postgres-password"
password=$(sed 's/\\/\\\\/g; s/:/\\:/g' "$POSTGRES_PASSWORD_FILE")
printf '*:*:*:%s:%s\n' "${POSTGRES_USER:-postgres}" "$password" > "$PGPASSFILE"
chown postgres:postgres "$PGPASSFILE"
chmod 600 "$PGPASSFILE"
unset password

exec /usr/local/bin/docker-entrypoint.sh "$@"
