CREATE OR REPLACE PROCEDURE gateway_auth(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    CALL auth_request(req,(session_data->>'id')::uuid,(session_data->>'user_id')::uuid,result);
END $$;
