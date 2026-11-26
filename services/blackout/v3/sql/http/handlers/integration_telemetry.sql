CREATE OR REPLACE PROCEDURE gateway_integration_telemetry(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    b jsonb=coalesce(req->'body','{}');
    r jsonb;

BEGIN
    r=bearer(req,'telemetry:write');
    CALL submit_telemetry((r->>'organization_id')::uuid,b,result);

    RETURN;
END $$;
