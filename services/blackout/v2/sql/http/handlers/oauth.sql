CREATE OR REPLACE PROCEDURE gateway_oauth(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    path text=req->>'path';
    q jsonb=coalesce(req->'query','{}');
    uid uuid=(session_data->>'user_id')::uuid;
    sid uuid=(session_data->>'id')::uuid;
    text_body text;

BEGIN
    CALL oauth_request(req,uid,result);

    IF path='/oauth2/authorize' AND uid IS NULL AND result->>'status'='302' THEN
        IF sid IS NULL THEN
            CALL new_session(NULL,result);

            SELECT s.id INTO sid FROM sessions s WHERE
                token_hash=hash(split_part(split_part(result->>'cookie','=',2),';',1));
        END IF;

        SELECT '/oauth2/authorize?'||string_agg(url_encode(key)||'='||url_encode(value),'&' ORDER BY key)
            INTO text_body FROM jsonb_each_text(q);

        UPDATE sessions SET return_to=text_body WHERE id=sid;
    END IF;

    RETURN;
END $$;
