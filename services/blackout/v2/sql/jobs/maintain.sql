CREATE OR REPLACE PROCEDURE maintain() LANGUAGE plpgsql SECURITY DEFINER
SET search_path=portal,public,pg_temp AS $$
BEGIN
    -- The deployment/operator pause gate covers every background mutation.
    -- Retention and reminders have their own transaction: a slow sweep must
    -- never hold an already projected workflow command before its COMMIT.
    IF NOT pg_try_advisory_xact_lock_shared(20260002)
        OR NOT pg_try_advisory_xact_lock(20260004) THEN
        RETURN;
    END IF;

    IF EXISTS(SELECT 1 FROM runtime WHERE id=true
        AND maintained_at<now()-interval '1 minute') THEN
        CALL maintenance();
        UPDATE runtime SET maintained_at=clock_timestamp() WHERE id=true;
    END IF;

END $$;
