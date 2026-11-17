CREATE OR REPLACE PROCEDURE submit_event(oid uuid, did uuid, destination text, subject text,
    payload jsonb, eid uuid DEFAULT portal.uuid7()) LANGUAGE plpgsql AS $$
DECLARE
    event outbox;
    error_state text;
    error_message text;
BEGIN
    event.id=eid;
    event.organization_id=oid;
    event.district_id=did;
    event.destination=destination;
    event.subject=subject;
    event.payload=payload;
    event.attempts=0;
    event.available_at=now();
    event.created_at=now();

    -- Delivery has no external side effects: both handlers update this database.
    -- Apply validated events before publishing their journal row when possible.
    -- The operator/deployment gate still forces durable queued delivery. A
    -- failed projection rolls back only its subtransaction and keeps the normal
    -- retry path; no partial projection can be acknowledged.
    IF pg_try_advisory_xact_lock_shared(20260002) THEN
        BEGIN
            IF destination='workflow' THEN
                CALL project_workflow(event);
                event.delivered_at=now();
            ELSIF destination='telemetry' THEN
                CALL ingest_telemetry(payload);
                event.delivered_at=now();
            END IF;
        EXCEPTION WHEN OTHERS THEN
            GET STACKED DIAGNOSTICS error_state=RETURNED_SQLSTATE,error_message=MESSAGE_TEXT;
            event.delivered_at=NULL;
            event.attempts=1;
            event.last_error_code=CASE WHEN error_state='P0001' AND error_message ~ '^[a-z][a-z0-9_]{0,63}$'
                THEN error_message ELSE error_state END;
            event.available_at=now()+interval '1 second';
        END;
    END IF;

    -- Successful events never enter the pending indexes and need no second
    -- tuple version or consumer COMMIT. The journal and projection are atomic.
    INSERT INTO outbox SELECT event.*;
END $$;
