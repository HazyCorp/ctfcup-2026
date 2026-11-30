CREATE OR REPLACE PROCEDURE project_workflow(event outbox) LANGUAGE plpgsql AS $$
DECLARE
    p jsonb=event.payload;
    kind text=p->>'kind';
    eid uuid=(p->>'id')::uuid;
    cid uuid=(p->>'command_id')::uuid;
    r jsonb;
    cmd workflow_commands;
    target text;
    m jsonb;
    step integer;
    reason text;
    decision jsonb;
    checked_at timestamptz;
    applied timestamptz;

BEGIN
    IF kind NOT IN ('workorder','switching','planned_outage') THEN
        PERFORM fail(400,'invalid_workflow');
    END IF;

    r=workflow_read(kind,eid,event.organization_id);

    IF EXISTS(SELECT 1 FROM workflow_history WHERE activity_id=event.id::text) THEN
        RETURN;
    END IF;

    IF r IS NULL THEN
        PERFORM fail(404,'not_found');
    END IF;

    IF cid IS NULL THEN
        IF event.subject<>'start' OR r->>'status'<>'pending' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        target=CASE kind WHEN 'workorder' THEN 'assigned' WHEN 'planned_outage' THEN 'scheduled' END;

    ELSE
        SELECT * INTO cmd FROM workflow_commands WHERE id=cid AND organization_id=event.organization_id AND
            entity_type=kind AND entity_id=eid FOR UPDATE;

        -- A queued delivery may outlive a start rejected during migration.
        IF cmd.status='rejected' THEN
            RETURN;
        END IF;

        IF cmd.status IS DISTINCT FROM 'pending' OR r->>'pending_command' IS DISTINCT FROM cid::text THEN
            PERFORM fail(409,'invalid_command');
        END IF;

        target=CASE
        WHEN kind='switching' AND cmd.action='start' AND r->>'status'='approved'
            AND r->'approved_version'=cmd.payload->'version'
            AND (r->>'version')::numeric=(cmd.payload->>'version')::numeric+1 THEN 'running'
        WHEN kind='switching' AND cmd.action='confirm_step' AND r->>'status'='running' THEN CASE WHEN
            (r->>'current_step')::int+1=jsonb_array_length(r->'steps') THEN 'completed' ELSE 'running' END
        WHEN kind='switching' AND cmd.action='cancel' AND r->>'status'='running' THEN 'cancelled'
        WHEN kind='workorder' AND cmd.action='accept' AND r->>'status'='assigned' THEN 'accepted'
        WHEN kind='workorder' AND cmd.action='report' AND r->>'status'='accepted' THEN 'reported'
        WHEN kind='workorder' AND cmd.action='close' AND r->>'status'='reported' THEN 'closed'
        WHEN kind='workorder' AND cmd.action='cancel' AND r->>'status' IN ('assigned','accepted','reported')
            THEN 'cancelled'
        WHEN kind='planned_outage' AND cmd.action='activate' AND r->>'status'='scheduled' THEN 'active'
        WHEN kind='planned_outage' AND cmd.action='complete' AND r->>'status'='active' THEN 'completed'
        WHEN kind='planned_outage' AND cmd.action='cancel' AND r->>'status' IN ('scheduled','active') THEN
            'cancelled' END;
    END IF;

    IF target IS NULL THEN
        PERFORM fail(409,'invalid_transition');
    END IF;

    -- Deliveries accepted by an older release may still be queued together.
    -- Among those deliveries, the first projection acquires the physical asset.
    IF (kind,cmd.action) IN (('switching','start'),('switching','confirm_step'),
                             ('workorder','accept'),('planned_outage','activate')) THEN
        reason=equipment_execution_conflict(event.organization_id,kind,eid,cmd.action,false);
        IF reason IS NOT NULL THEN
            target=CASE WHEN kind='switching' AND cmd.action='start' THEN 'cancelled' ELSE r->>'status' END;
        END IF;
    END IF;
    IF kind='workorder' AND target IN ('closed','cancelled') AND r->>'incident_id' IS NOT NULL THEN
        PERFORM id FROM incidents WHERE id=(r->>'incident_id')::uuid AND organization_id=event.organization_id
            FOR UPDATE;
    END IF;

    PERFORM workflow_state(kind,eid,target);

    IF kind='switching' AND cmd.action='confirm_step' AND reason IS NULL THEN
        UPDATE switching_programs SET current_step=current_step+1 WHERE id=eid;
    END IF;

    IF kind='workorder' AND cmd.action='report' THEN
        UPDATE workorders SET report_file_id=(cmd.payload->>'file_id')::uuid,
            report_comment=cmd.payload->>'comment' WHERE id=eid;
    END IF;

    IF kind='workorder' AND cmd.action IN ('close','cancel') THEN
        UPDATE workorders SET closure_comment=cmd.payload->>'comment' WHERE id=eid;
    END IF;

    m=jsonb_build_object('user_id',coalesce(cmd.actor_id,(r->>'author_id')::uuid),'organization_id',
        event.organization_id);

    IF target IN ('completed','closed','cancelled') THEN
        UPDATE asset_reservations SET active=false WHERE entity_type=kind AND entity_id=eid;
    END IF;

    IF kind='workorder' AND target='closed' AND r->>'incident_id' IS NOT NULL THEN
        UPDATE incidents SET status='resolved',version=version+1,updated_at=now() WHERE
            id=(r->>'incident_id')::uuid AND organization_id=event.organization_id AND status<>'resolved'
            AND NOT EXISTS (SELECT 1 FROM workorders WHERE organization_id=event.organization_id
                AND incident_id=(r->>'incident_id')::uuid AND status NOT IN ('closed','cancelled'));
        IF FOUND THEN
            CALL audit_event(m,event.district_id,'incident',(r->>'incident_id')::uuid,'resolved',
                jsonb_build_object('workorder_id',eid));
        END IF;
    END IF;

    UPDATE workflow_commands SET status=CASE WHEN reason IS NOT NULL THEN 'rejected' ELSE 'applied' END,applied_at=clock_timestamp()
        WHERE id=cid RETURNING authorization_checked_at,applied_at INTO checked_at,applied;
    INSERT INTO workflow_history VALUES(portal.uuid7(),event.organization_id,kind,eid,event.id::text,
        r->>'status',target,cid,now());

    decision=jsonb_build_object('command_id',cid);
    IF cid IS NOT NULL THEN
        decision=decision||jsonb_build_object('authorization_checked_at',checked_at,'applied_at',applied);
    END IF;
    IF reason IS NOT NULL THEN
        CALL audit_event(m,event.district_id,kind,eid,'command_rejected',
            decision||jsonb_build_object('reason',reason));
    ELSE
        CALL audit_event(m,event.district_id,kind,eid,target,decision);
    END IF;
END $$;
