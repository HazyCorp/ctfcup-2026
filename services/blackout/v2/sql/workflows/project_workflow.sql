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
    rejected boolean=false;

BEGIN
    IF kind NOT IN ('workorder','switching','planned_outage') THEN
        PERFORM fail(400,'invalid_workflow');
    END IF;

    IF EXISTS(SELECT 1 FROM workflow_history WHERE activity_id=event.id::text) THEN
        RETURN;
    END IF;

    r=workflow_read(kind,eid,event.organization_id);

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

    -- Older queues may already contain competing activations. The first
    -- projection claims the equipment. Leave a conflicting outage scheduled
    -- so dispatch can cancel it or submit a new activation after release.
    IF kind='planned_outage' AND target='active' AND outage_equipment_occupied(event.organization_id,eid,false) THEN
        target='scheduled';
        rejected=true;
    END IF;

    PERFORM workflow_state(kind,eid,target);

    IF kind='switching' AND cmd.action='confirm_step' THEN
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
            id=(r->>'incident_id')::uuid AND organization_id=event.organization_id;

        CALL audit_event(m,event.district_id,'incident',(r->>'incident_id')::uuid,'resolved',
            jsonb_build_object('workorder_id',eid));
    END IF;

    UPDATE workflow_commands SET status=CASE WHEN rejected THEN 'rejected' ELSE 'applied' END,applied_at=now()
        WHERE id=cid;
    INSERT INTO workflow_history VALUES(portal.uuid7(),event.organization_id,kind,eid,event.id::text,
        r->>'status',target,cid,now());

    IF rejected THEN
        CALL audit_event(m,event.district_id,kind,eid,'command_rejected',
            jsonb_build_object('command_id',cid,'reason','equipment_conflict'));
    ELSE
        CALL audit_event(m,event.district_id,kind,eid,target,jsonb_build_object('command_id',cid));
    END IF;
END $$;
