CREATE OR REPLACE PROCEDURE gateway_restoration(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    CALL restoration_request(m,req,result);
END $$;
