CREATE OR REPLACE FUNCTION file_owner(m jsonb, kind text, eid uuid, writing boolean) RETURNS jsonb LANGUAGE
    plpgsql AS $$
DECLARE
    r jsonb;

BEGIN
    IF kind NOT IN ('asset','incident','workorder') OR kind IS NULL THEN
        PERFORM fail(400,'invalid_owner');
    END IF;

    r=entity(m,kind,eid);

    IF writing THEN
        IF kind='asset' THEN
            PERFORM require_role(m,'engineer');

        ELSIF kind='incident' THEN
            PERFORM require_role(m,'dispatcher','senior_dispatcher');

        ELSE
            PERFORM require_role(m,'crew_lead');

            IF r->>'assignee_id'<>m->>'user_id' THEN
                PERFORM fail(403,'not_assignee');
            END IF;
        END IF;
    END IF;

    RETURN r;
END $$;
