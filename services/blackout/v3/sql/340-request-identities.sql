SET search_path = portal, public;

-- Older releases stored the client's retry key directly as the public row ID.
ALTER TABLE files ADD COLUMN IF NOT EXISTS request_id uuid;
CREATE UNIQUE INDEX IF NOT EXISTS files_request_by_actor_idx
    ON files(organization_id,created_by,coalesce(request_id,id));
ALTER TABLE workflow_commands ADD COLUMN IF NOT EXISTS request_id uuid;
CREATE UNIQUE INDEX IF NOT EXISTS workflow_request_by_actor_idx
    ON workflow_commands(organization_id,actor_id,coalesce(request_id,id));

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_constraint WHERE conrelid='portal.files'::regclass
                   AND conname='files_ready_digest') THEN
        -- Retain legacy metadata for recovery while requiring a digest on new writes.
        ALTER TABLE files ADD CONSTRAINT files_ready_digest
            CHECK (status<>'ready' OR (sha256 IS NOT NULL AND sha256 ~ '^[0-9a-f]{64}$')) NOT VALID;
    END IF;
END $$;
