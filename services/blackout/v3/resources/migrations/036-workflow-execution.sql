-- Calendar reservations identify the assets. Only an executing document or
-- its pending start command holds those assets across disjoint calendar slots.
CREATE OR REPLACE FUNCTION portal_equipment_execution_conflict(oid uuid, kind text, eid uuid, act text, include_pending boolean)
RETURNS text LANGUAGE plpgsql SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE
    equipment record;
BEGIN
    FOR equipment IN
        SELECT a.id,a.type FROM asset_reservations r JOIN assets a ON a.id=r.asset_id
        WHERE r.organization_id=oid AND r.entity_type=kind AND r.entity_id=eid AND r.active
        ORDER BY a.id FOR UPDATE OF a
    LOOP
        IF kind='switching' AND equipment.type<>'switch' THEN
            RETURN 'invalid_equipment';
        END IF;
    END LOOP;

    IF act='confirm_step' THEN
        RETURN NULL;
    END IF;

    -- Read the owners in a fresh statement after acquiring all asset locks.
    IF EXISTS (
        SELECT 1 FROM asset_reservations ours JOIN asset_reservations other
            ON other.organization_id=ours.organization_id AND other.asset_id=ours.asset_id AND other.active
        LEFT JOIN portal_switching_projection s ON other.entity_type='switching' AND s.id=other.entity_id
        LEFT JOIN workorders w ON other.entity_type='workorder' AND w.id=other.entity_id
        LEFT JOIN planned_outages p ON other.entity_type='planned_outage' AND p.id=other.entity_id
        LEFT JOIN workflow_commands c ON include_pending
            AND c.id=coalesce(s.pending_command,w.pending_command,p.pending_command)
        WHERE ours.organization_id=oid AND ours.entity_type=kind AND ours.entity_id=eid AND ours.active
            AND (other.entity_type,other.entity_id)<>(kind,eid)
            AND (s.status='running' OR w.status IN ('accepted','reported') OR p.status='active'
                OR (c.status='pending' AND (c.entity_type,c.action) IN
                    (('switching','start'),('workorder','accept'),('planned_outage','activate'))))
    ) THEN
        RETURN 'equipment_conflict';
    END IF;
    RETURN NULL;
END $$;

REVOKE ALL ON FUNCTION portal_equipment_execution_conflict(uuid,text,uuid,text,boolean) FROM PUBLIC;

-- Workorder submission runs inside SQL. The other two commands are written by
-- the API. Check at their common insertion point, after idempotent replay.
CREATE FUNCTION portal_guard_execution_command() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE
    reason text;
BEGIN
    reason=portal_equipment_execution_conflict(NEW.organization_id,NEW.entity_type,NEW.entity_id,NEW.action,true);
    IF reason='invalid_equipment' THEN
        PERFORM portal_domain_fail(409,'invalid-equipment','Программа требует коммутационный аппарат');
    ELSIF reason='equipment_conflict' THEN
        PERFORM portal_domain_fail(409,'equipment-conflict','Оборудование занято другой работой или переключением');
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION portal_guard_execution_command() FROM PUBLIC;
CREATE TRIGGER guard_execution_command BEFORE INSERT ON workflow_commands
FOR EACH ROW WHEN ((NEW.entity_type,NEW.action) IN
    (('switching','start'),('switching','confirm_step'),('workorder','accept'),('planned_outage','activate')))
EXECUTE FUNCTION portal_guard_execution_command();

CREATE INDEX workorders_unfinished_incident_idx ON workorders(organization_id,incident_id)
    WHERE incident_id IS NOT NULL AND status NOT IN ('closed','cancelled');
