SET search_path = portal, public;

-- These opaque values are retrieved by indexed IDs, never used as search or
-- join keys. Sampling/comparing large snapshots and ciphertext during ANALYZE
-- adds CPU and TOAST reads without helping any application plan.
ALTER TABLE file_contents ALTER COLUMN ciphertext SET STATISTICS 0;
ALTER TABLE audit ALTER COLUMN details SET STATISTICS 0;
ALTER TABLE outbox ALTER COLUMN payload SET STATISTICS 0;
ALTER TABLE workflow_commands ALTER COLUMN payload SET STATISTICS 0;
ALTER TABLE restoration_commands ALTER COLUMN response SET STATISTICS 0;
ALTER TABLE restoration_approvals ALTER COLUMN snapshot SET STATISTICS 0;
ALTER TABLE restoration_updates ALTER COLUMN details SET STATISTICS 0;
ALTER TABLE failed_messages ALTER COLUMN payload_base64 SET STATISTICS 0;
