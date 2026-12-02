-- Indexes so org-scoped pruning stays indexed (FK checks + queue pruning),
-- otherwise DELETE FROM organizations/districts/… degrades to O(n) per row.
CREATE INDEX IF NOT EXISTS audit_deliveries_delivered_idx
  ON audit_deliveries (delivered_at) WHERE delivered_at IS NOT NULL;
CREATE INDEX IF NOT EXISTS outbox_organization_id_idx
  ON outbox (organization_id);
CREATE INDEX IF NOT EXISTS password_reset_codes_organization_id_idx
  ON password_reset_codes (organization_id);
CREATE INDEX IF NOT EXISTS workflow_stream_entities_organization_id_idx
  ON workflow_stream_entities (organization_id);
CREATE INDEX IF NOT EXISTS workorder_assets_organization_id_idx
  ON workorder_assets (organization_id);
CREATE INDEX IF NOT EXISTS telemetry_aggregates_organization_id_idx
  ON telemetry_aggregates (organization_id);
CREATE INDEX IF NOT EXISTS workorders_report_file_id_idx
  ON workorders (report_file_id) WHERE report_file_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS workflow_history_command_id_idx
  ON workflow_history (command_id);
