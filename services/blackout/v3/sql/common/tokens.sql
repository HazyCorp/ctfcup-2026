CREATE OR REPLACE FUNCTION token() RETURNS text LANGUAGE sql VOLATILE AS $$ SELECT
    encode(gen_random_bytes(32),'hex') $$;

CREATE OR REPLACE FUNCTION hash(t text) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$ SELECT
    encode(digest(t,'sha256'),'hex') $$;
