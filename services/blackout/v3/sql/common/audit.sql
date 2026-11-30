CREATE OR REPLACE PROCEDURE audit_event(m jsonb, did uuid, kind text, id uuid, action text, details jsonb
    DEFAULT '{}') LANGUAGE plpgsql AS $$
DECLARE
    eid uuid=portal.uuid7();
    oid uuid=(m->>'organization_id')::uuid;

BEGIN
    INSERT INTO audit VALUES(eid,oid,did,(m->>'user_id')::uuid,kind,id,action,details,
        CASE WHEN details ? 'authorization_checked_at' THEN clock_timestamp() ELSE now() END);
    -- SSE invalidates views on reconnect and clients read the durable audit/API.
    -- A second outbox copy has no consumer or delivery side effect. Executable
    -- workflow and telemetry messages are still enqueued by their producers.
END $$;
