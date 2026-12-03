CREATE OR REPLACE PROCEDURE gateway_clients(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    CALL clients_request(m,req,result);
END $$;
