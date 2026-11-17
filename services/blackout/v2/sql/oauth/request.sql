CREATE OR REPLACE PROCEDURE oauth_request(req jsonb, uid uuid, INOUT result jsonb) LANGUAGE plpgsql AS $$
DECLARE
    path text=req->>'path';
    method text=req->>'method';
    b jsonb=coalesce(req->'body','{}');
    q jsonb=req->'query';
    c oidc_clients;
    base text=(SELECT value FROM settings WHERE key='public_base_url');
    secret text;
    client_name text;
    client_secret text;
    auth text=req#>>'{headers,authorization}';
    scopes jsonb;
    code oauth_codes;
    access text;
    s text;
    claims jsonb;
    identity jsonb;

BEGIN
    IF path IN ('/.well-known/openid-configuration','/.well-known/oauth-authorization-server') AND
        method='GET' THEN
        result=response(jsonb_build_object('issuer',base,'authorization_endpoint',base||'/oauth2/authorize',
            'token_endpoint',base||'/oauth2/token',
        'jwks_uri',base||'/oauth2/jwks','userinfo_endpoint',base||'/userinfo','revocation_endpoint',
            base||'/oauth2/revoke',
        'response_types_supported',jsonb_build_array('code'),'grant_types_supported',
            jsonb_build_array('authorization_code','client_credentials'),
        'subject_types_supported',jsonb_build_array('public'),'id_token_signing_alg_values_supported',
            jsonb_build_array('RS256'),
        'token_endpoint_auth_methods_supported',jsonb_build_array('none','client_secret_basic'),
            'code_challenge_methods_supported',jsonb_build_array('S256'),
        'scopes_supported',jsonb_build_array('openid','profile','assets:read','telemetry:write')));

    ELSIF path='/oauth2/authorize' AND method='GET' THEN
        SELECT * INTO c FROM oidc_clients WHERE client_id=q->>'client_id' AND type='public' AND enabled;

        IF NOT FOUND OR NOT c.redirect_uris ? (q->>'redirect_uri') THEN
            PERFORM fail(400,'invalid_client');
        END IF;

        IF uid IS NULL THEN
            result=jsonb_build_object('status',302,'location','/','body','{}'::jsonb);
            RETURN;
        END IF;

        PERFORM member(uid,c.organization_id);

        IF coalesce(q->>'response_type','')<>'code' OR coalesce(q->>'code_challenge_method','')<>'S256' OR
            coalesce(q->>'code_challenge','') !~ '^[A-Za-z0-9_-]{43}$' THEN
            PERFORM fail(400,'invalid_request');
        END IF;

        scopes=to_jsonb(regexp_split_to_array(coalesce(q->>'scope','openid'),' +'));

        IF NOT scopes ? 'openid' OR NOT c.scopes @> scopes THEN
            PERFORM fail(400,'invalid_scope');
        END IF;

        secret=token();
        INSERT INTO oauth_codes(code_hash,client_id,user_id,redirect_uri,challenge,nonce,scopes)
            VALUES(hash(secret),c.id,uid,q->>'redirect_uri',q->>'code_challenge',q->>'nonce',scopes);

        result=jsonb_build_object('status',302,'location',(q->>'redirect_uri')||CASE WHEN position('?' IN
            q->>'redirect_uri')>0 THEN '&' ELSE '?' END||'code='||secret||CASE WHEN q ? 'state' THEN
            '&state='||url_encode(q->>'state') ELSE '' END,'body','{}'::jsonb);

    ELSIF path='/oauth2/token' AND method='POST' THEN
        IF auth LIKE 'Basic %' THEN
            secret=convert_from(decode(substr(auth,7),'base64'),'UTF8');
            client_name=url_decode(split_part(secret,':',1));
            client_secret=url_decode(substr(secret,position(':' IN secret)+1));

        ELSE
            client_name=b->>'client_id';
        END IF;

        SELECT * INTO c FROM oidc_clients WHERE client_id=client_name AND enabled FOR SHARE;

        IF NOT FOUND THEN
            PERFORM fail(401,'invalid_client');
        END IF;

        IF b->>'grant_type'='client_credentials' THEN
            IF c.type<>'machine' OR client_secret IS NULL OR NOT portal.client_secret_matches(client_secret,c.secret_hash) THEN
                PERFORM fail(401,'invalid_client');
            END IF;

            scopes=CASE WHEN b ? 'scope' THEN to_jsonb(regexp_split_to_array(b->>'scope',' +')) ELSE c.scopes
                END;

            IF NOT c.scopes @> scopes THEN
                PERFORM fail(400,'invalid_scope');
            END IF;

            uid=NULL;

        ELSIF b->>'grant_type'='authorization_code' THEN
            IF c.type<>'public' THEN
                PERFORM fail(400,'unauthorized_client');
            END IF;

            SELECT * INTO code FROM oauth_codes WHERE code_hash=hash(b->>'code') AND expires_at>now() FOR
                UPDATE;

            IF NOT FOUND OR code.client_id<>c.id OR code.redirect_uri IS DISTINCT FROM b->>'redirect_uri' OR
                coalesce(b->>'code_verifier','') !~ '^[A-Za-z0-9._~-]{43,128}$' OR
                code.challenge<>base64url(digest(b->>'code_verifier','sha256')) THEN
                PERFORM fail(400,'invalid_grant');
            END IF;

            uid=code.user_id;
            PERFORM member(uid,c.organization_id);
            scopes=code.scopes;

            DELETE FROM oauth_codes WHERE code_hash=code.code_hash;
            claims=jsonb_build_object('iss',base,'sub',uid,'aud',c.client_id,'iat',floor(extract(epoch FROM
                now())),'exp',floor(extract(epoch FROM now()+interval '10 minutes')));

            IF code.nonce IS NOT NULL THEN
                claims=claims||jsonb_build_object('nonce',code.nonce);
            END IF;

        ELSE
            PERFORM fail(400,'unsupported_grant_type');
        END IF;

        access=token();
        INSERT INTO oauth_tokens(token_hash,client_id,user_id,scopes) VALUES(hash(access),c.id,uid,scopes);

        result=response(jsonb_build_object('access_token',access,'token_type','Bearer','expires_in',600,
            'scope',(SELECT string_agg(value,' ') FROM jsonb_array_elements_text(scopes)))||CASE WHEN claims
            IS NOT NULL THEN jsonb_build_object('_id_claims',claims) ELSE '{}'::jsonb END);

    ELSIF path='/userinfo' AND method='GET' THEN
        identity=bearer(req,'openid',false);
        SELECT response(jsonb_build_object('sub',id,'name',display_name,'email',email,'email_verified',
            email_verified)) INTO result FROM users WHERE id=(identity->>'user_id')::uuid;

    ELSIF path='/oauth2/revoke' AND method='POST' THEN
        -- A caller may revoke only a token it possesses; no token metadata is exposed.
        DELETE FROM oauth_tokens WHERE token_hash=hash(b->>'token');

        result=response('{}');

    ELSE
        PERFORM fail(404,'not_found');
    END IF;
END $$;
