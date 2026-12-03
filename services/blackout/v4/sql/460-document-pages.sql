SET search_path=portal,public;

CREATE INDEX IF NOT EXISTS switching_organization_page
    ON switching_programs(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS workorders_organization_page
    ON workorders(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS workorders_assignee_page
    ON workorders(organization_id,assignee_id,created_at DESC,id);
