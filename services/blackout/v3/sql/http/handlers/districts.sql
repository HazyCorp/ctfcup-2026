CREATE OR REPLACE PROCEDURE gateway_districts(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    method text=req->>'method';
    b jsonb=coalesce(req->'body','{}');
    oid uuid=(m->>'organization_id')::uuid;
    r jsonb;

BEGIN
    IF method='GET' THEN
        SELECT jsonb_build_object('items',coalesce(jsonb_agg(to_jsonb(t) ORDER BY name),'[]')) INTO r FROM
            districts t WHERE organization_id=oid AND visible(m,id);

    ELSIF method='POST' THEN
        PERFORM admin(m);

        INSERT INTO districts(id,organization_id,name) VALUES(portal.uuid7(),oid,required_text(b,
            'name',200)) RETURNING to_jsonb(districts) INTO r;

        CALL audit_event(m,(r->>'id')::uuid,'district',(r->>'id')::uuid,'created');

    ELSE
        PERFORM fail(405,'method_not_allowed');
    END IF;

    result=response(r,CASE method WHEN 'POST' THEN 201 ELSE 200 END);
    RETURN;
END $$;
