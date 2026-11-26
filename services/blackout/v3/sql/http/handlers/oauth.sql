CREATE OR REPLACE PROCEDURE gateway_oauth(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    IF req->>'path'='/oauth2/authorize' AND req->>'method'='GET' THEN
        CALL authorize_request(req,(session_data->>'id')::uuid,(session_data->>'user_id')::uuid,result);
    ELSE
        CALL oauth_request(req,(session_data->>'user_id')::uuid,result);
    END IF;
END $$;
