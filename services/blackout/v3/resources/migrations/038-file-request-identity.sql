-- Older clients supplied files.id as their retry key.
ALTER TABLE files ADD COLUMN request_id uuid;
CREATE UNIQUE INDEX files_request_by_actor_idx
    ON files(organization_id, created_by, coalesce(request_id, id));

ALTER TABLE files ADD CONSTRAINT files_ready_digest
    CHECK (status <> 'ready' OR (sha256 IS NOT NULL AND sha256 ~ '^[0-9a-f]{64}$')) NOT VALID;
