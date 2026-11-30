ALTER TABLE files ADD COLUMN object_cleaned_at timestamptz;
CREATE INDEX files_pending_cleanup ON files(updated_at)
    WHERE object_cleaned_at IS NULL AND status IN ('failed','pending');
