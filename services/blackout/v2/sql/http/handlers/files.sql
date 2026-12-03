CREATE OR REPLACE PROCEDURE gateway_files(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    CALL files_request(m,req,result);
END $$;
