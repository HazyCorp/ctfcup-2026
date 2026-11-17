\set ON_ERROR_STOP on
BEGIN;
SET LOCAL search_path=portal,public;
SELECT pg_advisory_xact_lock(20260004);
CREATE TEMP TABLE reminder_probe(id uuid,kind text,expected text);
DO $$
DECLARE
    source jsonb;
    rid uuid;
    name text;
    kind text;
    deadline timestamptz;
BEGIN
    FOREACH name IN ARRAY ARRAY['workorders','switching_programs','planned_outages'] LOOP
        kind=CASE name WHEN 'workorders' THEN 'workorder' WHEN 'switching_programs' THEN 'switching' ELSE 'planned_outage' END;
        EXECUTE format('SELECT to_jsonb(t) FROM %I t WHERE %s LIMIT 1',name,
            CASE name WHEN 'switching_programs' THEN $p$status='running'$p$
                WHEN 'workorders' THEN $p$status NOT IN ('closed','cancelled')$p$
                ELSE $p$status NOT IN ('completed','cancelled')$p$ END) INTO source;
        IF source IS NULL THEN RAISE EXCEPTION 'Fixture requires a % row',name; END IF;
        rid=portal.uuid7();
        deadline=CASE name WHEN 'workorders' THEN now()-interval '1 day' ELSE now()+interval '1 day' END;
        source=source||jsonb_build_object('id',rid,'workflow_id',rid::text,
            'scheduled_start',now()-interval '2 days','scheduled_end',deadline);
        EXECUTE format('INSERT INTO %I SELECT (jsonb_populate_record(NULL::%I,$1)).*',name,name) USING source;
        INSERT INTO reminder_probe VALUES(rid,kind,CASE WHEN deadline<now() THEN 'overdue' ELSE 'reminder' END);
    END LOOP;
END $$;
CALL maintenance();
DO $$ BEGIN
    IF (SELECT count(*) FROM audit a JOIN reminder_probe p ON p.id=a.entity_id
        AND p.kind=a.entity_type AND p.expected=a.action) <> 3 THEN
        RAISE EXCEPTION 'Missing or incorrect reminder';
    END IF;
END $$;
CALL maintenance();
DO $$ BEGIN
    IF (SELECT count(*) FROM audit a JOIN reminder_probe p ON p.id=a.entity_id
        AND p.kind=a.entity_type) <> 3 THEN RAISE EXCEPTION 'Duplicate reminder'; END IF;
END $$;
ROLLBACK;
