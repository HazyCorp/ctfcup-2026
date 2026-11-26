SET search_path = portal, public;

CREATE OR REPLACE PROCEDURE wal_probe()
AS '$libdir/blackout_crypto', 'blackout_wal_probe'
LANGUAGE C;
REVOKE ALL ON PROCEDURE wal_probe() FROM PUBLIC;
GRANT EXECUTE ON PROCEDURE wal_probe() TO blackout_jobs;
