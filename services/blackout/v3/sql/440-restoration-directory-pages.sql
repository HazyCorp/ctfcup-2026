SET search_path=portal,public;
-- The cursor order also works when many records have identical creation times.
CREATE INDEX IF NOT EXISTS restoration_plans_page_idx ON restoration_plans(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS restoration_crews_page_idx ON restoration_crews(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS restoration_vehicles_page_idx ON restoration_vehicles(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS restoration_warehouses_page_idx ON restoration_warehouses(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS restoration_materials_page_idx ON restoration_materials(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS restoration_templates_page_idx ON restoration_templates(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS memberships_directory_page_idx ON memberships(organization_id,created_at DESC,user_id);
CREATE INDEX IF NOT EXISTS districts_directory_page_idx ON districts(organization_id,created_at DESC,id);
CREATE INDEX IF NOT EXISTS incidents_directory_page_idx ON incidents(organization_id,created_at DESC,id);
