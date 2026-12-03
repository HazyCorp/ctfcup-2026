-- Authorization policy is native C; SQL remains the authoritative data store.
CREATE OR REPLACE FUNCTION member(uid uuid, oid uuid) RETURNS jsonb
AS '$libdir/blackout_crypto', 'blackout_member'
LANGUAGE C VOLATILE PARALLEL UNSAFE;

CREATE OR REPLACE FUNCTION require_role(m jsonb, VARIADIC allowed text[]) RETURNS void
AS '$libdir/blackout_crypto', 'blackout_require_role'
LANGUAGE C VOLATILE PARALLEL UNSAFE;

CREATE OR REPLACE FUNCTION admin(m jsonb) RETURNS void
AS '$libdir/blackout_crypto', 'blackout_admin'
LANGUAGE C VOLATILE PARALLEL UNSAFE;

CREATE OR REPLACE FUNCTION visible(m jsonb, district uuid) RETURNS boolean
AS '$libdir/blackout_crypto', 'blackout_visible'
LANGUAGE C STABLE PARALLEL UNSAFE;

CREATE OR REPLACE FUNCTION district(m jsonb, id uuid) RETURNS uuid
AS '$libdir/blackout_crypto', 'blackout_district'
LANGUAGE C VOLATILE PARALLEL UNSAFE;

CREATE OR REPLACE FUNCTION crew_only(m jsonb) RETURNS boolean
AS '$libdir/blackout_crypto', 'blackout_crew_only'
LANGUAGE C IMMUTABLE PARALLEL UNSAFE;
