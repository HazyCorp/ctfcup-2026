CREATE OR REPLACE PROCEDURE replay_message(m jsonb, eid uuid, b jsonb, INOUT result jsonb) LANGUAGE plpgsql
    AS $$
DECLARE
    r jsonb;
    p jsonb;
    original outbox;
    succeeded boolean=false;

BEGIN
    PERFORM require_role(m,'org_admin');
    PERFORM entity(m,'failed_message',eid);
    -- Match telemetry submission's event lock and the worker's outbox -> failure
    -- row order. A second operator must see the result of the first request.
    PERFORM pg_advisory_xact_lock(hashtextextended(eid::text,1));
    SELECT * INTO original FROM outbox WHERE id=eid AND organization_id=(m->>'organization_id')::uuid FOR UPDATE;
    r=entity(m,'failed_message',eid,true);
    PERFORM district(m,(r->>'district_id')::uuid);

    IF original.id IS NOT NULL AND (original.district_id IS DISTINCT FROM (r->>'district_id')::uuid
        OR original.destination IS DISTINCT FROM r->>'handler' OR original.subject IS DISTINCT FROM r->>'subject') THEN
        PERFORM fail(409,'not_replayable');
    END IF;
    IF r->>'handler'='workflow' AND b ? 'payload' THEN
        PERFORM fail(400,'immutable_workflow');
    END IF;
    IF r->>'handler' NOT IN ('workflow','telemetry') THEN
        PERFORM fail(409,'not_replayable');
    END IF;
    IF r->>'handler'='telemetry' AND original.id IS NOT NULL THEN
        p=coalesce(b->'payload',original.payload);
        IF coalesce(p->>'organization_id',original.organization_id::text)<>original.organization_id::text
            OR p->>'district_id' IS DISTINCT FROM original.district_id::text
            OR (p->>'asset_id')::uuid IS DISTINCT FROM (original.payload->>'asset_id')::uuid
            OR p->>'source_id' IS DISTINCT FROM original.payload->>'source_id'
            OR p->>'event_id' IS DISTINCT FROM eid::text THEN
            PERFORM fail(403,'forbidden');
        END IF;
        -- Canonicalize equivalent values (for example timestamp offsets)
        -- before comparing a duplicate correction to its queued payload.
        IF b ? 'payload' AND (r->>'replayed_at' IS NOT NULL OR original.delivered_at IS NULL) THEN
            CALL submit_telemetry(original.organization_id,p,result);
        END IF;
    END IF;
    IF r->>'replayed_at' IS NOT NULL THEN
        result=response('{"status":"delivered"}',202);
        RETURN;
    END IF;
    IF original.id IS NOT NULL AND original.delivered_at IS NULL THEN
        result=response('{"status":"pending"}',202);
        RETURN;
    END IF;

    IF r->>'handler'='workflow' THEN
        IF original.id IS NULL THEN
            -- Older retention could remove the journal. The failed delivery
            -- contains the same trusted envelope, including commandless starts.
            INSERT INTO outbox(id,organization_id,district_id,destination,subject,payload,created_at)
                VALUES(eid,(r->>'organization_id')::uuid,(r->>'district_id')::uuid,'workflow',r->>'subject',
                    convert_from(decode(r->>'payload_base64','base64'),'UTF8')::jsonb,(r->>'created_at')::timestamptz);
        ELSE
            UPDATE outbox SET delivered_at=NULL,attempts=0,available_at=now(),last_error_code=NULL WHERE id=eid;
        END IF;
    ELSE
        IF original.id IS NULL THEN
            PERFORM fail(409,'not_replayable');
        END IF;
        -- Corrections use the same canonicalization and provenance checks as
        -- the initial measurement. A validation error rolls back the deletion.
        DELETE FROM outbox WHERE id=eid;
        CALL submit_telemetry(original.organization_id,p,result);
        SELECT delivered_at IS NOT NULL AND last_error_code IS NULL INTO STRICT succeeded FROM outbox WHERE id=eid;
    END IF;
    UPDATE failed_messages SET replay_pending=NOT succeeded,replayed_at=CASE WHEN succeeded THEN now() END,
        replayed_by=(m->>'user_id')::uuid WHERE id=eid;
    CALL audit_event(m,(r->>'district_id')::uuid,'failed_message',eid,'replayed');
    result=response(jsonb_build_object('status',CASE WHEN succeeded THEN 'delivered' ELSE 'pending' END),202);
END $$;
