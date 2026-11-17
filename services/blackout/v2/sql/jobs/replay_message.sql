CREATE OR REPLACE PROCEDURE replay_message(m jsonb, eid uuid, b jsonb, INOUT result jsonb) LANGUAGE plpgsql
    AS $$
DECLARE
    r jsonb;
    p jsonb;
    original outbox;

BEGIN
    PERFORM require_role(m,'org_admin');
    r=entity(m,'failed_message',eid,true);

    SELECT * INTO original FROM outbox WHERE id=eid FOR UPDATE;

    IF NOT FOUND OR original.destination<>'telemetry' THEN
        PERFORM fail(409,'not_replayable');
    END IF;

    p=coalesce(b->'payload',original.payload);

    IF p->>'organization_id'<>m->>'organization_id' OR p->>'district_id' IS DISTINCT FROM
        original.district_id::text OR p->>'source_id' IS DISTINCT FROM original.payload->>'source_id' OR
        p->>'event_id' IS DISTINCT FROM eid::text THEN
        PERFORM fail(403,'forbidden');
    END IF;

    PERFORM district(m,original.district_id);

    -- Validate and replace the original submission transactionally, retaining its event ID.
    DELETE FROM outbox WHERE id=eid;

    CALL submit_telemetry(original.organization_id,p,result);
    UPDATE failed_messages SET replayed_at=now(),replayed_by=(m->>'user_id')::uuid WHERE id=eid;

    CALL audit_event(m,original.district_id,'failed_message',eid,'replayed');
    result=response('{"status":"pending"}',202);
END $$;
