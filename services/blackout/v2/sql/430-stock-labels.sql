SET search_path=portal,public;

-- A null snapshot identifies a row written before labels were recorded.
ALTER TABLE restoration_requirements ADD COLUMN IF NOT EXISTS resource_labels jsonb;
ALTER TABLE restoration_ledger ADD COLUMN IF NOT EXISTS resource_labels jsonb;
-- Keep labels outside the original decision document. A full plan can have
-- 5,000 requirement rows; each task's label dictionary is read independently.
CREATE TABLE IF NOT EXISTS restoration_approval_stock (
    approval_id uuid NOT NULL REFERENCES restoration_approvals(id),
    task_id uuid NOT NULL,
    labels jsonb NOT NULL,
    PRIMARY KEY (approval_id,task_id)
);
CREATE INDEX IF NOT EXISTS restoration_ledger_transfer_operation
    ON restoration_ledger(organization_id,actor_id,operation_id,material_id,kind)
    WHERE kind IN ('transfer_in','transfer_out');

CREATE OR REPLACE FUNCTION restoration_stock_labels(warehouse uuid, material uuid)
RETURNS jsonb LANGUAGE sql STABLE AS $$
    SELECT jsonb_build_object('warehouse_name',w.name,'material_name',n.name,'sku',n.sku,'unit',n.unit)
    FROM restoration_warehouses w JOIN restoration_materials n
      ON n.organization_id=w.organization_id AND n.district_id=w.district_id
    WHERE w.id=warehouse AND n.id=material
$$;
REVOKE ALL ON FUNCTION restoration_stock_labels(uuid,uuid) FROM PUBLIC,blackout_api,blackout_jobs;
