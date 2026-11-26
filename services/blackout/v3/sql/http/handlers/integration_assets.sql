CREATE OR REPLACE PROCEDURE gateway_integration_assets(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    r jsonb;

BEGIN
    r=bearer(req,'assets:read');
    SELECT response(jsonb_build_object('items',coalesce(jsonb_agg(to_jsonb(t)),'[]'))) INTO result FROM
        (SELECT id,district_id,designation,type,version FROM assets WHERE
        organization_id=(r->>'organization_id')::uuid ORDER BY designation LIMIT 1000) t;

    RETURN;
END $$;
