SET search_path = portal, public;

REVOKE ALL ON PROCEDURE maintain() FROM PUBLIC;
GRANT EXECUTE ON PROCEDURE maintain() TO blackout_jobs;

-- Older installations seeded maintained_at during bootstrap, before any sweep.
UPDATE runtime SET maintained_at='-infinity'
    WHERE id AND isfinite(maintained_at)
      AND maintained_at<=(SELECT completed_at FROM bootstrap_state WHERE phase='v2-ready');

-- Retention operates on time, independently of tenant/asset identity. BRIN
-- keeps append-only history indexes small; credential expiry uses a B-tree.
CREATE INDEX IF NOT EXISTS telemetry_receipts_retention
    ON telemetry_receipts USING brin(received_at);
CREATE INDEX IF NOT EXISTS telemetry_aggregates_retention
    ON telemetry_aggregates USING brin(bucket);
CREATE INDEX IF NOT EXISTS oauth_tokens_expiry ON oauth_tokens(expires_at);
CREATE INDEX IF NOT EXISTS oauth_codes_expiry ON oauth_codes(expires_at);
CREATE INDEX IF NOT EXISTS login_attempts_retention ON login_attempts(attempted_at);
CREATE INDEX IF NOT EXISTS failed_messages_retention
    ON failed_messages USING brin(created_at);
