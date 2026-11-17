-- Private, prepared table variants avoid repeated EXECUTE parsing/planning.
CREATE OR REPLACE FUNCTION workflow_read(kind text, id uuid, organization_id uuid) RETURNS jsonb
AS '$libdir/blackout_crypto', 'blackout_workflow_read' LANGUAGE C STRICT;

CREATE OR REPLACE FUNCTION workflow_pending(kind text, id uuid, command_id uuid) RETURNS jsonb
AS '$libdir/blackout_crypto', 'blackout_workflow_pending' LANGUAGE C STRICT;

CREATE OR REPLACE FUNCTION workflow_state(kind text, id uuid, state text) RETURNS void
AS '$libdir/blackout_crypto', 'blackout_workflow_state' LANGUAGE C STRICT;

CREATE OR REPLACE FUNCTION outage_equipment_occupied(oid uuid, eid uuid, include_pending boolean)
RETURNS boolean LANGUAGE plpgsql AS $$
BEGIN
    -- The caller holds its own outage row. Match the lock order in reserve_assets,
    -- then read the state after earlier equipment owners have committed.
    PERFORM a.id FROM assets a JOIN asset_reservations r ON r.asset_id=a.id
        WHERE r.organization_id=oid AND r.entity_type='planned_outage' AND r.entity_id=eid
        ORDER BY a.id FOR UPDATE OF a;
    RETURN EXISTS (
        SELECT 1 FROM asset_reservations ours
        JOIN asset_reservations other ON other.organization_id=ours.organization_id
            AND other.asset_id=ours.asset_id AND other.entity_type=ours.entity_type AND other.active
        JOIN planned_outages p ON p.id=other.entity_id AND p.organization_id=other.organization_id
        LEFT JOIN workflow_commands c ON c.id=p.pending_command
        WHERE ours.organization_id=oid AND ours.entity_type='planned_outage' AND ours.entity_id=eid
            AND p.id<>eid AND (p.status='active' OR (include_pending AND c.status='pending' AND c.action='activate'))
    );
END $$;
