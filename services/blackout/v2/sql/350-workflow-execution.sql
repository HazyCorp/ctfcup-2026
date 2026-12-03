SET search_path = portal, public;

CREATE INDEX IF NOT EXISTS workorders_unfinished_incident_idx ON workorders(organization_id,incident_id)
    WHERE incident_id IS NOT NULL AND status NOT IN ('closed','cancelled');

DROP FUNCTION IF EXISTS outage_equipment_occupied(uuid,uuid,boolean);
