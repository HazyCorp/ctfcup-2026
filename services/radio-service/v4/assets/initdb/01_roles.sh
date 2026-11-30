#!/bin/bash
# Provisioned by the Postgres container at first initialisation. Creates the two
# UNPRIVILEGED runtime roles:
#   radio_app     - used by the services (SELECT/INSERT/UPDATE, no DELETE on
#                   flag tables). This is the only DB credential a compromised
#                   service can read.
#   radio_cleaner - used by the scheduled cleanup container, may DELETE rows.
# The schema owner/superuser credential is never present in a service runtime.
set -euo pipefail

APP_PW="$(cat /run/radio-secrets/db_app_password)"
CLEANER_PW="$(cat /run/radio-secrets/db_cleaner_password)"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<-EOSQL
    DO \$\$
    BEGIN
        IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'radio_app') THEN
            CREATE ROLE radio_app LOGIN PASSWORD '${APP_PW}';
        END IF;
        IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'radio_cleaner') THEN
            CREATE ROLE radio_cleaner LOGIN PASSWORD '${CLEANER_PW}';
        END IF;
    END
    \$\$;
    GRANT CONNECT ON DATABASE ${POSTGRES_DB} TO radio_app;
    GRANT CONNECT ON DATABASE ${POSTGRES_DB} TO radio_cleaner;
EOSQL
