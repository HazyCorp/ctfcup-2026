-- Preserve per-workflow outbox ordering while dispatching independent workflows.
CREATE INDEX outbox_workflow_pending_idx
ON outbox ((payload->>'workflow_id'),created_at,id)
WHERE destination='temporal' AND delivered_at IS NULL;

CREATE INDEX topology_versions_organization_time_idx
ON topology_versions (organization_id,created_at DESC,id);
