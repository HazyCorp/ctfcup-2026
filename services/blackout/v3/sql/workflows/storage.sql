-- Private, prepared table variants avoid repeated EXECUTE parsing/planning.
CREATE OR REPLACE FUNCTION workflow_read(kind text, id uuid, organization_id uuid) RETURNS jsonb
AS '$libdir/blackout_crypto', 'blackout_workflow_read' LANGUAGE C STRICT;

CREATE OR REPLACE FUNCTION workflow_pending(kind text, id uuid, command_id uuid) RETURNS jsonb
AS '$libdir/blackout_crypto', 'blackout_workflow_pending' LANGUAGE C STRICT;

CREATE OR REPLACE FUNCTION workflow_state(kind text, id uuid, state text) RETURNS void
AS '$libdir/blackout_crypto', 'blackout_workflow_state' LANGUAGE C STRICT;

-- Calendar reservations identify the assets. Only an executing document or
-- its pending start command holds those assets across disjoint calendar slots.
CREATE OR REPLACE FUNCTION equipment_execution_conflict(oid uuid, kind text, eid uuid, act text, include_pending boolean)
RETURNS text LANGUAGE plpgsql AS $$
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
        LEFT JOIN switching_programs s ON other.entity_type='switching' AND s.id=other.entity_id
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
