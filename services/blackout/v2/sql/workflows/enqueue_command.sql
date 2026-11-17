CREATE OR REPLACE PROCEDURE enqueue_command(m jsonb, kind text, eid uuid, b jsonb, INOUT result jsonb)
    LANGUAGE plpgsql AS $$
DECLARE
    r jsonb;
    command workflow_commands;
    cid uuid=(b->>'command_id')::uuid;
    act text=b->>'action';
    did uuid;
    ids jsonb;
    file_row files;

BEGIN
    IF kind<>'workorder' THEN
        PERFORM require_role(m,'dispatcher','senior_dispatcher');
    END IF;

    IF cid IS NULL THEN
        PERFORM fail(400,'invalid_command');
    END IF;

    -- Claim command IDs globally before locking their target so replay cannot change its meaning.
    PERFORM pg_advisory_xact_lock(hashtextextended(cid::text,0));
    r=entity(m,kind,eid,true);
    did=(r->>'district_id')::uuid;

    SELECT * INTO command FROM workflow_commands WHERE id=cid;

    IF FOUND THEN
        IF command.organization_id<>(m->>'organization_id')::uuid OR command.actor_id<>(m->>'user_id')::uuid
            OR command.entity_type<>kind OR command.entity_id<>eid OR command.request_hash<>hash(b::text) THEN
            PERFORM fail(409,'command_conflict');
        END IF;

        result=r;
        RETURN;
    END IF;

    PERFORM version(r,b);

    IF r->>'pending_command' IS NOT NULL THEN
        PERFORM fail(409,'invalid_state');
    END IF;

    IF kind='switching' THEN
        IF act='start' THEN
            IF r->>'status'<>'approved' OR r->'approved_version'<>r->'version' THEN
                PERFORM fail(409,'approval_required');
            END IF;

            CALL validate_document(m,kind,did,r);
            SELECT jsonb_agg(s->'asset_id') INTO ids FROM jsonb_array_elements(r->'steps') s;

            CALL reserve_assets(m,did,ids,kind,eid,(r->>'scheduled_start')::timestamptz,
                (r->>'scheduled_end')::timestamptz);

        ELSIF act='confirm_step' THEN
            IF r->>'status'<>'running' THEN
                PERFORM fail(409,'invalid_state');
            END IF;

            PERFORM required_text(b,'comment',5000);

            IF b->'conditions_confirmed' IS DISTINCT FROM 'true'::jsonb OR b->>'observed_state' IS DISTINCT
                FROM (r->'steps'->((r->>'current_step')::int)->>'action') THEN
                PERFORM fail(400,'confirmation_required');
            END IF;

        ELSIF act='cancel' THEN
            IF r->>'status'<>'running' THEN
                PERFORM fail(409,'invalid_state');
            END IF;

            PERFORM required_text(b,'comment',5000);

        ELSE
            PERFORM fail(400,'invalid_action');
        END IF;

    ELSIF kind='workorder' THEN
        IF act IN ('accept','report') THEN
            PERFORM require_role(m,'crew_lead');

            IF r->>'assignee_id'<>m->>'user_id' THEN
                PERFORM fail(403,'not_assignee');
            END IF;

        ELSE
            PERFORM require_role(m,'dispatcher','senior_dispatcher');
        END IF;

        IF NOT ((act='accept' AND r->>'status'='assigned') OR (act='report' AND r->>'status'='accepted') OR
            (act='close' AND r->>'status'='reported') OR (act='cancel' AND r->>'status' IN ('assigned',
                'accepted','reported'))) THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        IF act<>'accept' THEN
            PERFORM required_text(b,'comment',10000);
        END IF;

        IF act='report' THEN
            SELECT * INTO file_row FROM files WHERE id=(b->>'file_id')::uuid AND
                organization_id=(m->>'organization_id')::uuid AND owner_type='workorder' AND owner_id=eid AND
                status='ready';

            IF NOT FOUND THEN
                PERFORM fail(400,'report_file_required');
            END IF;
        END IF;

    ELSIF kind='planned_outage' THEN
        IF NOT ((act='activate' AND r->>'status'='scheduled') OR (act='complete' AND r->>'status'='active') OR
            (act='cancel' AND r->>'status' IN ('scheduled','active'))) THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        PERFORM required_text(b,'comment',5000);

        IF act='activate' AND now()<(r->>'scheduled_start')::timestamptz THEN
            PERFORM fail(409,'before_scheduled_start');
        END IF;
        IF act='activate' AND outage_equipment_occupied((m->>'organization_id')::uuid,eid,true) THEN
            PERFORM fail(409,'equipment_conflict');
        END IF;

    ELSE
        PERFORM fail(400,'invalid_entity');
    END IF;

    INSERT INTO workflow_commands(id,organization_id,entity_type,entity_id,action,actor_id,request_hash,
        payload) VALUES(cid,(m->>'organization_id')::uuid,kind,eid,act,(m->>'user_id')::uuid,hash(b::text),b);
    result=workflow_pending(kind,eid,cid);
    CALL submit_event((m->>'organization_id')::uuid,did,'workflow','command',
        jsonb_build_object('kind',kind,'id',eid,'command_id',cid));

    CALL audit_event(m,did,kind,eid,'command_requested',jsonb_build_object('command_id',cid,'action',act));
END $$;
