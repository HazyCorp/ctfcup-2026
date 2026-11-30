CREATE OR REPLACE FUNCTION response(b jsonb, status integer DEFAULT 200) RETURNS jsonb
AS '$libdir/blackout_crypto', 'blackout_response' LANGUAGE C IMMUTABLE PARALLEL SAFE;
