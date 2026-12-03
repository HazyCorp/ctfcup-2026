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

CREATE OR REPLACE PROCEDURE new_anonymous_session(peer text, INOUT result jsonb) LANGUAGE plpgsql AS $$
DECLARE
    source text=coalesce(nullif(peer,''),'local');
BEGIN
    PERFORM pg_advisory_xact_lock(811,41);
    IF EXISTS (SELECT FROM sessions WHERE user_id IS NULL AND expires_at>now() AND anonymous_peer=source OFFSET 51199)
       OR EXISTS (SELECT FROM sessions WHERE user_id IS NULL AND expires_at>now() OFFSET 1638399) THEN
        PERFORM fail(429,'session_limit','Слишком много новых сеансов. Повторите позже.');
    END IF;
    CALL new_session(NULL,result);
    UPDATE sessions SET anonymous_peer=source,expires_at=created_at+interval '10 minutes'
      WHERE token_hash=hash(split_part(split_part(result->>'cookie','=',2),';',1));
END $$;

CREATE OR REPLACE PROCEDURE complete_signin(uid uuid, continuation text, change_required boolean,
    INOUT result jsonb) LANGUAGE plpgsql AS $$
BEGIN
    CALL new_session(uid,result);
    IF continuation LIKE '/oauth2/authorize?%' AND continuation !~ '[[:cntrl:]]' THEN
        IF change_required THEN
            UPDATE sessions SET return_to=continuation WHERE
                token_hash=hash(split_part(split_part(result->>'cookie','=',2),';',1));
        ELSE
            result=jsonb_set(result,'{body,redirect_url}',to_jsonb(continuation));
        END IF;
    END IF;
END $$;
