SET search_path = portal, public;

-- Status changes are frequent and tenant-local lists are small. Indexing status
-- forced every transition to rewrite all indexes instead of using HOT updates.
-- The plan/sequence unique index already serves task lookups by plan.
DROP INDEX IF EXISTS restoration_tasks_plan;
DROP INDEX IF EXISTS restoration_plans_board;
CREATE INDEX IF NOT EXISTS restoration_plans_scope
    ON restoration_plans(organization_id,district_id,deadline);
DROP INDEX IF EXISTS workorders_assignee_idx;
DROP INDEX IF EXISTS workorders_district_idx;
CREATE INDEX IF NOT EXISTS workorders_assignee
    ON workorders(organization_id,assignee_id);
CREATE INDEX IF NOT EXISTS workorders_district
    ON workorders(organization_id,district_id);

-- Leave room for newer tuple versions on the same heap page. These changes
-- apply to future pages without rewriting or blocking the existing database.
ALTER TABLE restoration_plans SET (fillfactor=75);
ALTER TABLE restoration_tasks SET (fillfactor=75);
ALTER TABLE workorders SET (fillfactor=75);
ALTER TABLE switching_programs SET (fillfactor=80);
ALTER TABLE planned_outages SET (fillfactor=80);
ALTER TABLE outbox SET (fillfactor=80,autovacuum_vacuum_scale_factor=0,
    autovacuum_vacuum_threshold=256,autovacuum_vacuum_cost_delay=5);

-- Retention must not scan the entire durable event journal every minute.
CREATE INDEX IF NOT EXISTS outbox_delivered_retention
    ON outbox USING brin(delivered_at);
