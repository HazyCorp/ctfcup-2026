SET search_path=portal,public;
CREATE INDEX IF NOT EXISTS files_owner_time_idx ON files(organization_id,owner_type,owner_id,created_at DESC,id);
