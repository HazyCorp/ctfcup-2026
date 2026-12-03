-- Admission is serialized only for the initial anonymous write. Authenticated
-- sessions and normal reads of an existing CSRF token need no admission lock.
ALTER TABLE spring_session ADD COLUMN anonymous_peer text;
CREATE INDEX spring_anonymous_expiry ON spring_session(expiry_time) WHERE principal_name IS NULL;
CREATE INDEX spring_anonymous_peer ON spring_session(anonymous_peer,expiry_time) WHERE principal_name IS NULL;

CREATE FUNCTION portal_anonymous_session() RETURNS trigger LANGUAGE plpgsql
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
                   AND anonymous_peer=NEW.anonymous_peer OFFSET 255)
           OR EXISTS (SELECT FROM spring_session WHERE principal_name IS NULL AND expiry_time>now_ms OFFSET 8191) THEN
            RAISE EXCEPTION USING ERRCODE='P0829', MESSAGE='anonymous session budget reached';
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER limit_anonymous_session BEFORE INSERT OR UPDATE ON spring_session
FOR EACH ROW EXECUTE FUNCTION portal_anonymous_session();
UPDATE spring_session SET expiry_time=creation_time+600000
WHERE principal_name IS NULL AND expiry_time>creation_time+600000;
