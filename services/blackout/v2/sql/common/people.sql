CREATE OR REPLACE FUNCTION person(m jsonb, did uuid, uid uuid, role text DEFAULT NULL) RETURNS uuid LANGUAGE
    plpgsql AS $$
DECLARE
    target jsonb;

BEGIN
    target=member(uid,(m->>'organization_id')::uuid);

    IF role IS NOT NULL THEN
        PERFORM require_role(target,role);
    END IF;

    PERFORM district(target,did);
    RETURN uid;
END $$;
