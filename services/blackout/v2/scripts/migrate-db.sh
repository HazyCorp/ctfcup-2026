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

# The upstream image creates the database on its first start. Resume if that
# start stopped after initdb but before CREATE DATABASE. A session lock covers
# the existence check and CREATE DATABASE, which must run outside a transaction.
psql -Xw -v ON_ERROR_STOP=1 -d postgres -v target_db="$PGDATABASE" <<'SQL'
SELECT pg_advisory_lock(2026111601);
SELECT format('CREATE DATABASE %I', :'target_db') WHERE NOT EXISTS
    (SELECT FROM pg_database WHERE datname=:'target_db') \gexec
SQL

migration_script=$(mktemp)
trap 'rm -f "$migration_script"' EXIT

cat > "$migration_script" <<'SQL'
SELECT pg_advisory_xact_lock(2026111601);
-- Let in-flight jobs finish before taking schema locks. New ticks skip this gate.
SELECT pg_advisory_xact_lock(20260002);
SELECT to_regclass('portal.bootstrap_state') IS NOT NULL AS installed \gset
\if :installed
DO $$ BEGIN
    IF NOT EXISTS (SELECT FROM portal.bootstrap_state WHERE phase='v2-ready') THEN
        RAISE EXCEPTION 'Unrecognized Blackout installation in the target database';
    END IF;
END $$;
\else
-- A rolled-back initial installation leaves the standard empty database.
-- Keep every object in an unknown or partially restored database untouched.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_namespace WHERE nspname NOT IN ('public','information_schema')
               AND nspname !~ '^pg_')
        OR EXISTS (SELECT FROM pg_depend WHERE refclassid='pg_namespace'::regclass
                   AND refobjid='public'::regnamespace)
        OR EXISTS (SELECT FROM pg_extension WHERE extname <> 'plpgsql')
        OR EXISTS (SELECT FROM pg_largeobject_metadata) THEN
        RAISE EXCEPTION 'Cannot initialize Blackout in a nonempty database without its installation marker';
    END IF;
END $$;
\i /opt/blackout/sql/001-schema.sql
\endif
\i /opt/blackout/sql/005-credentials.sql
\i /opt/blackout/sql/010-common.sql
\i /opt/blackout/sql/020-auth.sql
\i /opt/blackout/sql/030-domain.sql
\i /opt/blackout/sql/040-workflows.sql
\i /opt/blackout/sql/050-files.sql
\i /opt/blackout/sql/060-oauth.sql
\i /opt/blackout/sql/070-telemetry.sql
\i /opt/blackout/sql/080-jobs.sql
\if :installed
\else
\i /opt/blackout/sql/090-http.sql
\i /opt/blackout/sql/100-bootstrap.sql
\endif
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

psql -Xw -v ON_ERROR_STOP=1 --single-transaction -f "$migration_script"
