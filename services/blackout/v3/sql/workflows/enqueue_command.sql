CREATE OR REPLACE PROCEDURE enqueue_command(m jsonb, kind text, eid uuid, b jsonb, INOUT result jsonb)
    LANGUAGE plpgsql AS $$
DECLARE
    r jsonb;
    command workflow_commands;
    request_key uuid=(b->>'command_id')::uuid;
    oid uuid=(m->>'organization_id')::uuid;
    uid uuid=(m->>'user_id')::uuid;
    cid uuid;
    act text=b->>'action';
    did uuid;
    ids jsonb;
    file_row files;
    reason text;
    checked_at timestamptz;

BEGIN
    -- Match grant_membership's user-before-membership lock order. A queued
    -- command carries the decision taken here across later permission changes.
    PERFORM 1 FROM users WHERE id=uid AND enabled FOR SHARE;
    IF NOT FOUND THEN PERFORM fail(403,'forbidden'); END IF;
    SELECT to_jsonb(ms) INTO m FROM memberships ms
        WHERE ms.user_id=uid AND ms.organization_id=oid AND ms.enabled FOR SHARE;
    IF NOT FOUND THEN PERFORM fail(403,'forbidden'); END IF;

    IF kind<>'workorder' THEN
        PERFORM require_role(m,'dispatcher','senior_dispatcher');
    END IF;

    IF request_key IS NULL THEN
        PERFORM fail(400,'invalid_command');
    END IF;

    -- Serialize retries from this actor before locking the target document.
    PERFORM pg_advisory_xact_lock(hashtextextended(oid::text||uid::text||request_key::text,0));
    r=entity(m,kind,eid,true);
    did=(r->>'district_id')::uuid;

    SELECT * INTO command FROM workflow_commands WHERE organization_id=oid AND actor_id=uid
        AND coalesce(request_id,id)=request_key;

    IF FOUND THEN
        IF command.entity_type<>kind OR command.entity_id<>eid OR command.request_hash<>hash(b::text) THEN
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

    ELSE
        PERFORM fail(400,'invalid_entity');
    END IF;

    cid=portal.uuid7();
    IF (kind,act) IN (('switching','start'),('switching','confirm_step'),
                       ('workorder','accept'),('planned_outage','activate')) THEN
        reason=equipment_execution_conflict((m->>'organization_id')::uuid,kind,eid,act,true);
        IF reason IS NOT NULL THEN
            PERFORM fail(409,reason);
        END IF;
    END IF;

    checked_at=clock_timestamp();
    INSERT INTO workflow_commands(id,organization_id,entity_type,entity_id,action,actor_id,request_hash,
        payload,request_id,authorization_checked_at) VALUES(cid,oid,kind,eid,act,uid,hash(b::text),b,request_key,checked_at);
    result=workflow_pending(kind,eid,cid);
    CALL audit_event(m,did,kind,eid,'command_requested',jsonb_build_object(
        'command_id',cid,'action',act,'authorization_checked_at',checked_at));
    CALL submit_event((m->>'organization_id')::uuid,did,'workflow','command',
        jsonb_build_object('kind',kind,'id',eid,'command_id',cid));

END $$;
