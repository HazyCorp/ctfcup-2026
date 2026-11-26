SET search_path = portal, public;

CREATE TABLE IF NOT EXISTS attachment_keys (
    version integer PRIMARY KEY,
    wrapped_key bytea NOT NULL
);
REVOKE ALL ON attachment_keys FROM PUBLIC, blackout_api, blackout_jobs;

CREATE OR REPLACE FUNCTION attachment_data_key(key_version integer) RETURNS text
LANGUAGE sql STABLE STRICT SET search_path = pg_catalog AS $$
    SELECT public.pgp_sym_decrypt(wrapped_key, pg_read_file('/run/blackout-admin/attachment-wrap-key'))
    FROM portal.attachment_keys WHERE version = key_version
$$;
REVOKE ALL ON FUNCTION attachment_data_key(integer) FROM PUBLIC;

-- PostgreSQL stores the constant default for historical rows in the catalog.
-- Switching the default afterwards does not rewrite the existing ciphertext.
ALTER TABLE file_contents ADD COLUMN IF NOT EXISTS key_version integer NOT NULL DEFAULT 1;
ALTER TABLE file_contents ALTER COLUMN key_version SET DEFAULT 2;

DO $$
DECLARE
    old_key text := (SELECT value FROM portal.settings WHERE key='file_key');
    wrapping_key text := pg_read_file('/run/blackout-admin/attachment-wrap-key');
BEGIN
    IF NOT EXISTS (SELECT FROM portal.attachment_keys WHERE version = 2) THEN
        IF old_key IS NOT NULL THEN
            INSERT INTO portal.attachment_keys VALUES
                (1, public.pgp_sym_encrypt(old_key, wrapping_key, 'cipher-algo=aes256,s2k-mode=1'));
        ELSIF EXISTS (SELECT FROM portal.file_contents) THEN
            RAISE EXCEPTION 'Missing historical attachment data key';
        END IF;
        INSERT INTO portal.attachment_keys VALUES
            (2, public.pgp_sym_encrypt(encode(public.gen_random_bytes(32), 'hex'), wrapping_key,
                                       'cipher-algo=aes256,s2k-mode=1'));
    END IF;
    -- Check the external secret on redeployment and after restoring a backup.
    IF EXISTS (SELECT FROM portal.attachment_keys WHERE nullif(portal.attachment_data_key(version), '') IS NULL)
       OR (old_key IS NOT NULL AND old_key IS DISTINCT FROM portal.attachment_data_key(1)) THEN
        RAISE EXCEPTION 'Invalid attachment data key';
    END IF;
    DELETE FROM portal.settings WHERE key='file_key';
END $$;
