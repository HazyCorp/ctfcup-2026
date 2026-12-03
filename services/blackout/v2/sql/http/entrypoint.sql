-- The application body is serialized once by PostgreSQL. nginx only parses
-- the small metadata envelope, except when it signs OIDC claims.
DROP PROCEDURE IF EXISTS http(jsonb);
CREATE PROCEDURE http(req jsonb, OUT result jsonb, OUT body text)
AS '$libdir/blackout_crypto', 'blackout_http'
LANGUAGE C SECURITY DEFINER SET search_path=portal,public,pg_temp;

-- Existing installations already have the role; a fresh install grants this
-- in 100-bootstrap.sql after creating it. Never grant helper routines publicly.
DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='blackout_api') THEN
        ALTER ROLE blackout_api SET session_preload_libraries = 'blackout_crypto';
        GRANT EXECUTE ON PROCEDURE http(jsonb) TO blackout_api;
    END IF;
END $$;
