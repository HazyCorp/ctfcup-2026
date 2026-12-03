-- These tables lacked an organization-leading index; their collection endpoints
-- (also used to poll planned workflows) otherwise scan all teams' documents.
CREATE INDEX planned_outages_organization_time_idx
ON planned_outages (organization_id,created_at DESC,id);
CREATE INDEX shifts_organization_time_idx
ON shifts (organization_id,created_at DESC,id);
