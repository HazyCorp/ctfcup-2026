SET search_path=portal,public;
-- Validate restored ciphertext before accepting the deployment. An installed
-- constraint also protects versions still in use when rotating or restoring keys.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_constraint WHERE conrelid='portal.file_contents'::regclass
                   AND conname='file_contents_key_version_fkey') THEN
        ALTER TABLE file_contents ADD CONSTRAINT file_contents_key_version_fkey
            FOREIGN KEY(key_version) REFERENCES attachment_keys(version);
    END IF;
END $$;
