CREATE OR REPLACE PROCEDURE oauth_request(req jsonb, uid uuid, INOUT result jsonb) LANGUAGE plpgsql AS $$
DECLARE
    path text=req->>'path';
    method text=req->>'method';
    b jsonb=coalesce(req->'body','{}');
    c oidc_clients;
    base text;
    scopes jsonb;
    code oauth_codes;
    access text;
    claims jsonb;
    identity jsonb;

BEGIN
    IF path IN ('/.well-known/openid-configuration','/.well-known/oauth-authorization-server') AND
        method='GET' THEN
        SELECT value INTO base FROM settings WHERE key='public_base_url';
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
        'scopes_supported',jsonb_build_array('openid','profile','email','assets:read','telemetry:write')));

    ELSIF path='/oauth2/token' AND method='POST' THEN
        SELECT value INTO base FROM settings WHERE key='public_base_url' FOR SHARE;
        c=oauth_request_client(req);
        IF b->>'grant_type'='client_credentials' THEN
            IF c.type<>'machine' THEN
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

            -- A credential change locks the same user before it clears that user's grants.
            SELECT u.id INTO uid FROM users u JOIN oauth_codes g ON g.user_id=u.id
                WHERE u.enabled AND NOT u.must_change_password AND g.code_hash=hash(b->>'code')
                  AND g.client_id=c.id AND g.expires_at>now() FOR SHARE OF u;
            IF NOT FOUND THEN
                PERFORM fail(400,'invalid_grant');
            END IF;
            SELECT * INTO code FROM oauth_codes WHERE code_hash=hash(b->>'code') AND expires_at>now() FOR
                UPDATE;

            IF NOT FOUND OR code.user_id<>uid OR code.client_id<>c.id OR code.redirect_uri IS DISTINCT FROM b->>'redirect_uri' OR
                coalesce(b->>'code_verifier','') !~ '^[A-Za-z0-9._~-]{43,128}$' OR
                code.challenge<>base64url(digest(b->>'code_verifier','sha256')) THEN
                PERFORM fail(400,'invalid_grant');
            END IF;

            PERFORM member(uid,c.organization_id);
            scopes=code.scopes;

            DELETE FROM oauth_codes WHERE code_hash=code.code_hash;
            claims=jsonb_build_object('iss',base,'sub',uid,'aud',c.client_id,'iat',floor(extract(epoch FROM
                now())),'exp',floor(extract(epoch FROM now()+interval '10 minutes')));

            IF code.authenticated_at IS NOT NULL THEN
                claims=claims||jsonb_build_object('auth_time',floor(extract(epoch FROM code.authenticated_at)));
            END IF;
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
        SELECT response(jsonb_build_object('sub',id)
            || CASE WHEN identity->'scopes' ? 'profile' THEN jsonb_build_object('name',display_name) ELSE '{}'::jsonb END
            || CASE WHEN identity->'scopes' ? 'email' THEN jsonb_build_object('email',email,'email_verified',email_verified) ELSE '{}'::jsonb END)
        INTO result FROM users WHERE id=(identity->>'user_id')::uuid;

    ELSIF path='/oauth2/revoke' AND method='POST' THEN
        c=oauth_request_client(req);
        DELETE FROM oauth_tokens WHERE token_hash=hash(b->>'token') AND client_id=c.id;

        result=response('{}');

    ELSE
        PERFORM fail(404,'not_found');
    END IF;
END $$;
