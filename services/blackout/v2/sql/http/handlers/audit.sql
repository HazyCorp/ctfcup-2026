CREATE OR REPLACE PROCEDURE gateway_audit(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    oid uuid=(m->>'organization_id')::uuid;

BEGIN
    SELECT response(jsonb_build_object('items',coalesce(jsonb_agg(to_jsonb(t)),'[]'))) INTO result FROM
        (SELECT * FROM audit WHERE organization_id=oid AND visible(m,district_id) ORDER BY created_at
        DESC,id LIMIT 500) t;

    RETURN;
END $$;
