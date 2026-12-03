CREATE INDEX incidents_organization_time_idx ON incidents(organization_id,created_at DESC,id);
CREATE INDEX switching_organization_time_idx ON switching_programs(organization_id,created_at DESC,id);
CREATE INDEX workorders_organization_time_idx ON workorders(organization_id,created_at DESC,id);
CREATE INDEX workorders_assignee_time_idx ON workorders(organization_id,assignee_id,created_at DESC,id);
CREATE INDEX workflow_history_page_idx ON workflow_history(organization_id,entity_type,entity_id,created_at DESC,id DESC);
