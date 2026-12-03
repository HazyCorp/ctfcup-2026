SET search_path=portal,public;

-- Older rows retain NULL because submission and authorization have distinct times.
ALTER TABLE workflow_commands ADD COLUMN IF NOT EXISTS authorization_checked_at timestamptz;
