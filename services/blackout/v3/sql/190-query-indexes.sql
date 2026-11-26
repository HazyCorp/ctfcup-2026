SET search_path = portal, public;

-- Plan detail is read after every transition. Avoid scanning every tenant's
-- approval snapshots when retrieving one plan's history.
CREATE INDEX IF NOT EXISTS restoration_approvals_plan
    ON restoration_approvals(plan_id,created_at DESC,id);

-- The primary key covers forward dependencies. Reverse lookups are used when
-- deleting tasks and validating their successors.
CREATE INDEX IF NOT EXISTS restoration_dependencies_predecessor
    ON restoration_dependencies(predecessor_id,task_id);

-- Task deletion checks history and clears update references through foreign
-- keys. Without these indexes a single draft deletion scans all tenants' logs.
CREATE INDEX IF NOT EXISTS restoration_ledger_task
    ON restoration_ledger(task_id) WHERE task_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS restoration_updates_task
    ON restoration_updates(task_id) WHERE task_id IS NOT NULL;

-- Tenant lists must stay proportional to one organization's data, including
-- after many checker rounds have populated the other organizations.
CREATE INDEX IF NOT EXISTS shifts_organization_time
    ON shifts(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS topology_organization_time
    ON topology_versions(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS planned_outages_organization_time
    ON planned_outages(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS oidc_clients_organization
    ON oidc_clients(organization_id);

-- Password/session revocation and resource guards otherwise scan all tenants.
CREATE INDEX IF NOT EXISTS reset_codes_user ON password_reset_codes(user_id);
CREATE INDEX IF NOT EXISTS reset_codes_expiry ON password_reset_codes(expires_at);
CREATE INDEX IF NOT EXISTS oauth_tokens_user ON oauth_tokens(user_id);
CREATE INDEX IF NOT EXISTS oauth_codes_user ON oauth_codes(user_id);
CREATE INDEX IF NOT EXISTS restoration_stock_material
    ON restoration_stock(material_id,warehouse_id);

-- Each consumer can read its ordered batch directly. Keep completed journal
-- rows out of the hot indexes and vacuum based on queue churn, not log size.
CREATE INDEX IF NOT EXISTS outbox_commands_ready ON outbox(created_at,id)
    WHERE delivered_at IS NULL AND destination IN ('workflow','telemetry');
CREATE INDEX IF NOT EXISTS outbox_notifications_ready ON outbox(created_at,id)
    WHERE delivered_at IS NULL AND destination NOT IN ('workflow','telemetry');
DROP INDEX IF EXISTS outbox_pending_idx;
ALTER TABLE outbox SET (autovacuum_vacuum_scale_factor=0.005,
    autovacuum_vacuum_threshold=1000, autovacuum_analyze_scale_factor=0.01);
