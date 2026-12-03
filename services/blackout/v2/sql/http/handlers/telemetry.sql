CREATE OR REPLACE PROCEDURE gateway_telemetry(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    CALL telemetry_request(m,req,result);
END $$;
