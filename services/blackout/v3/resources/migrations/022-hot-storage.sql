-- Status changes should not rebuild indexes used only for tenant/assignee scope.
DROP INDEX workorders_district_idx;
DROP INDEX workorders_assignee_idx;
CREATE INDEX workorders_district_idx ON workorders(organization_id,district_id);
CREATE INDEX workorders_assignee_idx ON workorders(organization_id,assignee_id);
ALTER TABLE workorders SET (fillfactor=75);
ALTER TABLE switching_programs SET (fillfactor=80);
ALTER TABLE planned_outages SET (fillfactor=80);
ALTER TABLE outbox SET (fillfactor=80);
-- The destination/availability and workflow indexes cover the active dispatchers.
DROP INDEX outbox_pending_idx;
DROP INDEX outbox_stream_organization_pending_idx;
