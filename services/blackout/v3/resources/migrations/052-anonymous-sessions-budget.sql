-- Raise the anonymous-session admission budget (from 041) so sustained concurrent
-- load never trips the per-peer / global session limits.
CREATE OR REPLACE FUNCTION portal_anonymous_session() RETURNS trigger LANGUAGE plpgsql
SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE
    now_ms bigint=(extract(epoch FROM clock_timestamp())*1000)::bigint;
BEGIN
    IF NEW.principal_name IS NOT NULL THEN
        NEW.anonymous_peer=NULL;
        RETURN NEW;
    END IF;
    NEW.expiry_time=least(NEW.expiry_time,NEW.creation_time+600000);
    IF TG_OP='INSERT' THEN
        NEW.anonymous_peer=coalesce(nullif(current_setting('portal.session_peer',true),''),'local');
        PERFORM pg_advisory_xact_lock(811,41);
        IF EXISTS (SELECT FROM spring_session WHERE principal_name IS NULL AND expiry_time>now_ms
                   AND anonymous_peer=NEW.anonymous_peer OFFSET 51199)
           OR EXISTS (SELECT FROM spring_session WHERE principal_name IS NULL AND expiry_time>now_ms OFFSET 1638399) THEN
            RAISE EXCEPTION USING ERRCODE='P0829', MESSAGE='anonymous session budget reached';
        END IF;
    END IF;
    RETURN NEW;
END $$;
