SET search_path = portal, public;

-- Reminder deduplication should not walk the full per-entity audit history.
-- Keep workflow status columns out of indexes so transitions retain HOT updates.
CREATE INDEX IF NOT EXISTS audit_reminders
    ON audit(organization_id,entity_type,entity_id,created_at DESC)
    WHERE action IN ('overdue','reminder');
