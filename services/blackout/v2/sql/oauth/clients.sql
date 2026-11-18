CREATE OR REPLACE FUNCTION client_view(c oidc_clients) RETURNS jsonb LANGUAGE sql IMMUTABLE AS $$ SELECT
    to_jsonb(c)-ARRAY['secret_hash','enabled','created_by','organization_id'] $$;

CREATE OR REPLACE PROCEDURE clients_request(m jsonb, req jsonb, INOUT result jsonb) LANGUAGE plpgsql AS $$
DECLARE
    b jsonb=req->'body';
    c oidc_clients;
    secret text;
    redirects jsonb=coalesce(b->'redirect_uris','[]');
    scopes jsonb=b->'scopes';
    s text;
    cid uuid=portal.uuid7();

BEGIN
    IF req->>'method' IN ('POST','DELETE') THEN
        PERFORM 1 FROM organizations WHERE id=(m->>'organization_id')::uuid FOR NO KEY UPDATE;
        m=member((m->>'user_id')::uuid,(m->>'organization_id')::uuid);
    END IF;
    PERFORM admin(m);

    IF req->>'method'='GET' AND req->>'path'='/api/oidc/clients' THEN
        SELECT response(jsonb_build_object('items',coalesce(jsonb_agg(client_view(t) ORDER BY created_at),
            '[]'))) INTO result FROM oidc_clients t WHERE organization_id=(m->>'organization_id')::uuid AND
            enabled;

    ELSIF req->>'method'='POST' AND req->>'path'='/api/oidc/clients' THEN
        PERFORM required_text(b,'name',150);

        IF coalesce(b->>'type','') NOT IN ('public','machine') OR jsonb_typeof(scopes) IS DISTINCT FROM
            'array' OR jsonb_array_length(scopes)=0 OR jsonb_typeof(redirects)<>'array' THEN
            PERFORM fail(400,'invalid_client');
        END IF;

        FOR s IN SELECT value FROM jsonb_array_elements_text(scopes) LOOP
            IF (b->>'type'='public' AND s NOT IN ('openid','profile','email')) OR (b->>'type'='machine' AND s NOT IN
                ('assets:read','telemetry:write')) THEN
                PERFORM fail(400,'invalid_scope');
            END IF;
        END LOOP;

        IF b->>'type'='public' THEN
            IF NOT scopes ? 'openid' OR jsonb_array_length(redirects) NOT BETWEEN 1 AND 10 THEN
                PERFORM fail(400,'invalid_client');
            END IF;

            FOR s IN SELECT value FROM jsonb_array_elements_text(redirects) LOOP
                IF s ~ '[[:cntrl:]#@,\\]' OR s !~
                    '^(https://[^/? ]+|http://(localhost|127\.0\.0\.1|\[::1\])(:[0-9]+)?)(/[^# ]*)?$' THEN
                    PERFORM fail(400,'invalid_redirect_uri');
                END IF;
            END LOOP;

        ELSE
            IF jsonb_array_length(redirects)<>0 THEN
                PERFORM fail(400,'invalid_client');
            END IF;

            secret=token();
        END IF;

        INSERT INTO oidc_clients(id,organization_id,client_id,name,type,secret_hash,redirect_uris,scopes,
            created_by)
        VALUES(cid,(m->>'organization_id')::uuid,'portal-'||cid,b->>'name',b->>'type',CASE WHEN secret
            IS NOT NULL THEN portal.client_secret_hash(secret) END,redirects,scopes,(m->>'user_id')::uuid)
            RETURNING * INTO c;

        result=response(client_view(c)||CASE WHEN secret IS NOT NULL THEN jsonb_build_object('client_secret',
            secret) ELSE '{}'::jsonb END,201);

        CALL audit_event(m,NULL,'oidc_client',cid,'created');

    ELSIF req->>'method'='DELETE' AND req->>'path' ~ '^/api/oidc/clients/[0-9a-f-]+$' THEN
        cid=split_part(req->>'path','/',5)::uuid;
        UPDATE oidc_clients SET enabled=false WHERE id=cid AND organization_id=(m->>'organization_id')::uuid
            AND enabled RETURNING * INTO c;

        IF NOT FOUND THEN
            PERFORM fail(404,'not_found');
        END IF;

        DELETE FROM oauth_tokens WHERE client_id=cid;
        DELETE FROM oauth_codes WHERE client_id=cid;

        CALL audit_event(m,NULL,'oidc_client',cid,'revoked');
        result=response('{"ok":true}');

    ELSE
        PERFORM fail(405,'method_not_allowed');
    END IF;
END $$;

CREATE OR REPLACE FUNCTION oauth_request_client(req jsonb) RETURNS oidc_clients LANGUAGE plpgsql AS $$
DECLARE
    auth text=req#>>'{headers,authorization}';
    requested_id text=req#>>'{body,client_id}';
    credentials text;
    password text;
    separator integer;
    c oidc_clients;
BEGIN
    IF auth IS NOT NULL THEN
        IF auth NOT LIKE 'Basic %' OR requested_id IS NOT NULL THEN
            PERFORM fail(401,'invalid_client');
        END IF;
        BEGIN
            credentials=convert_from(decode(substr(auth,7),'base64'),'UTF8');
            separator=position(':' IN credentials);
            IF separator>0 THEN
                requested_id=url_decode(left(credentials,separator-1));
                password=url_decode(substr(credentials,separator+1));
            END IF;
        EXCEPTION WHEN data_exception THEN
            PERFORM fail(401,'invalid_client');
        END;
    END IF;
    SELECT * INTO c FROM oidc_clients WHERE client_id=requested_id AND enabled FOR SHARE;
    IF NOT FOUND OR (c.type='public' AND auth IS NOT NULL) OR
        (c.type='machine' AND (password IS NULL OR portal.client_secret_matches(password,c.secret_hash) IS NOT TRUE)) THEN
        PERFORM fail(401,'invalid_client');
    END IF;
    RETURN c;
END $$;
