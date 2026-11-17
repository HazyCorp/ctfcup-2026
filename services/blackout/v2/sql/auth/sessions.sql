CREATE OR REPLACE PROCEDURE new_session(uid uuid, INOUT result jsonb) LANGUAGE plpgsql AS $$
DECLARE
    secret text=token();
    csrf_secret text=token();

BEGIN
    INSERT INTO sessions(token_hash,user_id,csrf) VALUES(hash(secret),uid,csrf_secret);

    -- The new session invalidates the previous CSRF token. Return its replacement
    -- with the cookie so clients need no extra request before the next mutation.
    result=jsonb_set(result,'{body}',coalesce(result->'body','{}')||
        jsonb_build_object('csrf_token',csrf_secret));

    result=result||jsonb_build_object('cookie',
        'BLACKOUT_SESSION='||secret||'; Path=/; HttpOnly; SameSite=Lax'||
    CASE WHEN (SELECT value FROM settings WHERE key='public_base_url') LIKE 'https://%' THEN '; Secure' ELSE
        '' END);
END $$;
