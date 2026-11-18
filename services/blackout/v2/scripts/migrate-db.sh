#!/bin/sh
set -eu

# The postgres role is used only by this one-shot deployment container. Neither
# nginx module has table, schema or migration permissions.
PGPASSWORD=$(cat /run/secrets/postgres-password)
: "${PGPASSWORD:?}"
export PGPASSWORD
export PGHOST="${PGHOST:-postgres}"
export PGUSER=postgres
export PGDATABASE="${POSTGRES_DB:-blackout}"
export PGCONNECT_TIMEOUT=5

migration_script=$(mktemp)
trap 'rm -f "$migration_script"' EXIT

cat > "$migration_script" <<'SQL'
SELECT pg_advisory_xact_lock(2026111601);
-- Let in-flight jobs finish before taking schema locks. New ticks skip this gate.
SELECT pg_advisory_xact_lock(20260002);
\i /opt/blackout/sql/005-credentials.sql
\i /opt/blackout/sql/010-common.sql
\i /opt/blackout/sql/020-auth.sql
\i /opt/blackout/sql/030-domain.sql
\i /opt/blackout/sql/040-workflows.sql
\i /opt/blackout/sql/050-files.sql
\i /opt/blackout/sql/060-oauth.sql
\i /opt/blackout/sql/070-telemetry.sql
\i /opt/blackout/sql/080-jobs.sql
CREATE TABLE IF NOT EXISTS portal.schema_migrations (name text PRIMARY KEY, applied_at timestamptz NOT NULL DEFAULT now());
SELECT NOT EXISTS (SELECT 1 FROM portal.schema_migrations WHERE name='110-restoration-schema.sql') AS install_restoration \gset
\if :install_restoration
\i /opt/blackout/sql/110-restoration-schema.sql
\endif
SQL

# Procedures are repeatable. DDL is applied once, transactionally with the new
# procedure definitions; any failure rolls the entire deployment back.
for migration in /opt/blackout/sql/1[2-9][0-9]-*.sql /opt/blackout/sql/[2-9][0-9][0-9]-*.sql; do
    [ -f "$migration" ] || continue
    printf '\\i %s\n' "$migration" >> "$migration_script"
done

printf '\\i /opt/blackout/sql/090-http.sql\n' >> "$migration_script"

psql -X -v ON_ERROR_STOP=1 --single-transaction -f "$migration_script"
