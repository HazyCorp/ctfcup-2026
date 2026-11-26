CREATE OR REPLACE FUNCTION bearer(req jsonb, scope text DEFAULT NULL, machine boolean DEFAULT true) RETURNS
    jsonb LANGUAGE plpgsql AS $$
DECLARE
    t oauth_tokens;
    c oidc_clients;
    secret text=req#>>'{headers,authorization}';

BEGIN
    IF secret IS NULL OR secret NOT LIKE 'Bearer %' THEN
        PERFORM fail(401,'unauthorized');
    END IF;

    SELECT * INTO t FROM oauth_tokens WHERE token_hash=hash(substr(secret,8)) AND expires_at>now();

    IF NOT FOUND THEN
        PERFORM fail(401,'invalid_token');
    END IF;

    SELECT * INTO c FROM oidc_clients WHERE id=t.client_id AND enabled;

    IF NOT FOUND OR (machine AND c.type<>'machine') OR (NOT machine AND (c.type<>'public' OR t.user_id
        IS NULL)) THEN
        PERFORM fail(401,'invalid_token');
    END IF;

    IF scope IS NOT NULL AND (NOT t.scopes ? scope OR NOT c.scopes ? scope) THEN
        PERFORM fail(403,'insufficient_scope');
    END IF;

    IF req#>>'{headers,x-organization-id}' IS NOT NULL AND
        req#>>'{headers,x-organization-id}'<>c.organization_id::text THEN
        PERFORM fail(403,'forbidden');
    END IF;

    IF t.user_id IS NOT NULL THEN
        PERFORM member(t.user_id,c.organization_id);
    END IF;

    RETURN jsonb_build_object('organization_id',c.organization_id,'client_id',c.id,'user_id',t.user_id,
        'scopes',(SELECT coalesce(jsonb_agg(value),'[]'::jsonb)
            FROM jsonb_array_elements_text(t.scopes) WHERE c.scopes ? value));
END $$;
