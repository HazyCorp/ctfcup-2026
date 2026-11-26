SET search_path = portal, public;

CREATE OR REPLACE FUNCTION password_hash(secret text) RETURNS text
AS '$libdir/blackout_crypto', 'blackout_password_hash'
LANGUAGE C STRICT VOLATILE PARALLEL UNSAFE;

CREATE OR REPLACE FUNCTION argon2_verify(secret text, stored text) RETURNS boolean
AS '$libdir/blackout_crypto', 'blackout_password_verify'
LANGUAGE C STRICT IMMUTABLE PARALLEL UNSAFE;

CREATE OR REPLACE FUNCTION password_needs_rehash(stored text) RETURNS boolean
AS '$libdir/blackout_crypto', 'blackout_password_needs_rehash'
LANGUAGE C STRICT STABLE PARALLEL UNSAFE;

CREATE OR REPLACE FUNCTION password_matches(secret text, stored text) RETURNS boolean
LANGUAGE plpgsql SET search_path = pg_catalog, portal, public AS $$
BEGIN
    IF secret IS NULL OR stored IS NULL OR octet_length(secret)>72 THEN
        RETURN false;
    END IF;

    IF stored LIKE '$argon2id$%' THEN
        RETURN portal.argon2_verify(secret,stored);
    END IF;

    -- Retain existing accounts without resetting passwords or flag credentials.
    IF stored ~ '^\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53}$' THEN
        RETURN public.crypt(secret,stored)=stored;
    END IF;

    RETURN false;
END $$;

-- Machine secrets are random 256-bit tokens, not human passwords. A digest is
-- sufficient here, as for session/access tokens, and avoids password-KDF work.
CREATE OR REPLACE FUNCTION client_secret_hash(secret text) RETURNS text
LANGUAGE sql STRICT IMMUTABLE SET search_path = pg_catalog, public AS $$
    SELECT 'sha256$'||encode(public.digest(secret,'sha256'),'hex')
$$;

CREATE OR REPLACE FUNCTION client_secret_matches(secret text, stored text) RETURNS boolean
LANGUAGE plpgsql SET search_path = pg_catalog, portal, public AS $$
BEGIN
    IF secret IS NULL OR stored IS NULL THEN
        RETURN false;
    END IF;

    IF stored LIKE 'sha256$%' THEN
        RETURN portal.client_secret_hash(secret)=stored;
    END IF;

    RETURN portal.password_matches(secret,stored);
END $$;

REVOKE ALL ON FUNCTION password_hash(text), argon2_verify(text,text), password_needs_rehash(text),
    password_matches(text,text), client_secret_hash(text), client_secret_matches(text,text) FROM PUBLIC;
