SET search_path = portal, public;

CREATE TABLE IF NOT EXISTS schema_migrations (
    name text PRIMARY KEY,
    applied_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO schema_migrations(name) VALUES('110-restoration-schema.sql') ON CONFLICT DO NOTHING;

-- Per-schema defaults cannot revoke the global default PUBLIC EXECUTE grant.

-- Repair existing databases as well as future routines created by postgres.
ALTER DEFAULT PRIVILEGES REVOKE EXECUTE ON ROUTINES FROM PUBLIC;
REVOKE ALL ON ALL ROUTINES IN SCHEMA portal FROM PUBLIC;
