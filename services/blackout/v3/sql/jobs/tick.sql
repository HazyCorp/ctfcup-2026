CREATE OR REPLACE PROCEDURE tick() LANGUAGE plpgsql SECURITY DEFINER SET search_path=portal,public,pg_temp
    AS $$
DECLARE
    event outbox;
    error_state text;
    error_message text;
    rt runtime;

BEGIN
    -- Workers share the pause gate. Row locks below assign each event to one
    -- transaction; an exclusive operator lock can still pause the whole queue.
    IF NOT pg_try_advisory_xact_lock_shared(20260002) THEN
        RETURN;
    END IF;

    -- Notification-only events must not delay commands that change workflow state.
    -- Keep FIFO ordering within the executable queue and retain the same atomic
    -- projection, retry and acknowledgement transaction.
    FOR event IN SELECT * FROM outbox
        WHERE delivered_at IS NULL AND available_at<=now()
          AND destination IN ('workflow','telemetry')
        ORDER BY created_at,id LIMIT 32 FOR UPDATE SKIP LOCKED LOOP
        BEGIN
            IF event.destination='workflow' THEN
                CALL project_workflow(event);

            ELSIF event.destination='telemetry' THEN
                CALL ingest_telemetry(event.payload);
            END IF;

            -- Domain events remain in the durable outbox; SSE clients refresh from the API.
            UPDATE outbox SET delivered_at=now(),last_error_code=NULL WHERE id=event.id;
            UPDATE failed_messages SET replay_pending=false,replayed_at=now() WHERE id=event.id AND replay_pending;
        EXCEPTION WHEN OTHERS THEN
            GET STACKED DIAGNOSTICS error_state=RETURNED_SQLSTATE,error_message=MESSAGE_TEXT;
            IF error_state='P0001' AND error_message ~ '^[a-z][a-z0-9_]{0,63}$' THEN
                error_state=error_message;
            END IF;

            IF event.attempts>=4 THEN
                INSERT INTO failed_messages(id,organization_id,district_id,handler,subject,payload_base64,
                    error_code,deliveries,created_at) VALUES(event.id,event.organization_id,event.district_id,
                    event.destination,event.subject,encode(convert_to(event.payload::text,'UTF8'),'base64'),
                    error_state,event.attempts+1,now()) ON CONFLICT(id) DO UPDATE
                    SET error_code=excluded.error_code,payload_base64=excluded.payload_base64,
                        deliveries=failed_messages.deliveries+excluded.deliveries,created_at=excluded.created_at,
                        replay_pending=false,replayed_at=NULL;
                UPDATE outbox SET delivered_at=now(),attempts=attempts+1,last_error_code=error_state WHERE
                    id=event.id;

            ELSE
                UPDATE outbox SET attempts=attempts+1,available_at=now()+interval
                    '1 second'*(event.attempts+1),last_error_code=error_state WHERE id=event.id;
            END IF;
        END;
    END LOOP;

    -- These events only invalidate API views. No handler or per-row exception
    -- block is needed; acknowledgement is still durable and transactional.
    WITH ready AS (
        SELECT id FROM outbox
        WHERE delivered_at IS NULL AND available_at<=now()
          AND destination NOT IN ('workflow','telemetry')
        ORDER BY created_at,id LIMIT 1000 FOR UPDATE SKIP LOCKED
    )
    UPDATE outbox SET delivered_at=now(),last_error_code=NULL
        FROM ready WHERE outbox.id=ready.id;

    -- Elect housekeeping only. Slow maintenance must not serialize unrelated
    -- workflow/telemetry consumers or hold their queue locks.
    IF NOT pg_try_advisory_xact_lock(20260003) THEN
        RETURN;
    END IF;

    SELECT * INTO rt FROM runtime WHERE id=true;
    IF rt.heartbeat<now()-interval '1 second' THEN
        UPDATE runtime SET heartbeat=now() WHERE id=true;
    END IF;

    IF rt.simulated_at<now()-interval '2 seconds' THEN
        CALL simulate();

        UPDATE runtime SET simulated_at=now() WHERE id=true;
    END IF;

END $$;
