CREATE OR REPLACE PROCEDURE authorize_request(req jsonb, sid uuid, uid uuid, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    q jsonb=req->'query';
    c oidc_clients;
    s sessions;
    scopes jsonb;
    requested_prompt text[]=string_to_array(q->>'prompt', ' ');
    callback text;
    response_query text;
    interaction_error text;
    must_change boolean;
    continuation text;
    secret text;
BEGIN
    -- Serialize issuance with a change of issuer and with client revocation.
    PERFORM 1 FROM settings WHERE key='public_base_url' FOR SHARE;
    SELECT * INTO c FROM oidc_clients WHERE client_id=q->>'client_id' AND type='public' AND enabled FOR SHARE;
    IF NOT FOUND OR (c.redirect_uris ? (q->>'redirect_uri')) IS NOT TRUE THEN
        PERFORM fail(400,'invalid_client');
    END IF;

    IF coalesce(q->>'response_type','')<>'code' OR coalesce(q->>'code_challenge_method','')<>'S256'
        OR coalesce(q->>'code_challenge','') !~ '^[A-Za-z0-9_-]{43}$' THEN
        PERFORM fail(400,'invalid_request');
    END IF;
    scopes=to_jsonb(regexp_split_to_array(coalesce(q->>'scope','openid'),' +'));
    IF NOT scopes ? 'openid' OR NOT c.scopes @> scopes THEN
        PERFORM fail(400,'invalid_scope');
    END IF;

    IF uid IS NOT NULL THEN
        -- Credential changes lock the user before deleting sessions, grants and codes.
        SELECT must_change_password INTO must_change FROM users WHERE id=uid AND enabled FOR SHARE;
        SELECT * INTO s FROM sessions WHERE id=sid AND user_id=uid AND expires_at>now() FOR NO KEY UPDATE;
        IF must_change IS NULL OR s.id IS NULL THEN
            uid=NULL;
            sid=NULL;
        END IF;
    END IF;

    IF (q ? 'prompt' AND (coalesce(cardinality(requested_prompt),0)=0
            OR NOT requested_prompt <@ ARRAY['none','login','consent','select_account']
            OR ('none'=ANY(requested_prompt) AND cardinality(requested_prompt)<>1)))
        OR (q ? 'max_age' AND coalesce(q->>'max_age','') !~ '^[0-9]{1,12}$') THEN
        interaction_error='invalid_request';
    ELSIF 'login'=ANY(requested_prompt) OR ('none'=ANY(requested_prompt) AND (uid IS NULL OR must_change)) THEN
        interaction_error='login_required';
    ELSIF 'consent'=ANY(requested_prompt) THEN
        interaction_error='consent_required';
    ELSIF 'select_account'=ANY(requested_prompt) THEN
        interaction_error='account_selection_required';
    ELSIF uid IS NULL OR must_change THEN
        -- Only a local authorization request is retained across the sign-in boundary.
        SELECT '/oauth2/authorize?'||string_agg(url_encode(key)||'='||url_encode(value),'&' ORDER BY key)
            INTO continuation FROM jsonb_each_text(q);
        result=jsonb_build_object('status',302,'location','/','body','{}'::jsonb);
        IF sid IS NULL THEN
            CALL new_anonymous_session(req->>'peer',result);
            SELECT id INTO sid FROM sessions WHERE
                token_hash=hash(split_part(split_part(result->>'cookie','=',2),';',1));
        END IF;
        UPDATE sessions SET return_to=continuation WHERE id=sid;
        RETURN;
    ELSIF q ? 'max_age' AND (q->>'max_age')::bigint < extract(epoch FROM now()-s.created_at) THEN
        interaction_error='login_required';
    END IF;

    IF interaction_error IS NULL THEN
        PERFORM member(uid,c.organization_id);
        secret=token();
        INSERT INTO oauth_codes(code_hash,client_id,user_id,redirect_uri,challenge,nonce,scopes,authenticated_at)
            VALUES(hash(secret),c.id,uid,q->>'redirect_uri',q->>'code_challenge',q->>'nonce',scopes,s.created_at);
        response_query='code='||secret;
    ELSE
        response_query='error='||interaction_error;
    END IF;
    callback=q->>'redirect_uri';
    result=jsonb_build_object('status',302,'location',callback||
        CASE WHEN position('?' IN callback)>0 THEN '&' ELSE '?' END||response_query||
        CASE WHEN q ? 'state' THEN '&state='||url_encode(q->>'state') ELSE '' END,'body','{}'::jsonb);
END $$;
