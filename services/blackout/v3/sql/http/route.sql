CREATE OR REPLACE FUNCTION native_route(req jsonb) RETURNS jsonb
AS '$libdir/blackout_crypto', 'blackout_route'
LANGUAGE C STRICT VOLATILE PARALLEL UNSAFE;

CREATE OR REPLACE PROCEDURE route(req jsonb, INOUT result jsonb) LANGUAGE plpgsql AS $$
BEGIN
    result=native_route(req);
END $$;
