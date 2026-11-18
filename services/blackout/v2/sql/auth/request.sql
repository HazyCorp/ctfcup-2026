CREATE OR REPLACE PROCEDURE auth_request(req jsonb, sid uuid, uid uuid, INOUT result jsonb) LANGUAGE plpgsql
    AS $$
DECLARE
    path text=req->>'path';
    method text=req->>'method';
    b jsonb=coalesce(req->'body','{}');
    u users;
    oid uuid;
    m jsonb;
    code text;
    reset password_reset_codes;
    issuer jsonb;
    target uuid;
    return_to text;
    login_email text;
    owner_code boolean;
    code_digest text;

BEGIN
    IF path='/api/auth/csrf' AND method='GET' THEN
        IF sid IS NULL THEN
            result=response('{}');

            CALL new_anonymous_session(req->>'peer',result);
            SELECT s.id INTO sid FROM sessions s WHERE
                token_hash=hash(split_part(split_part(result->>'cookie','=',2),';',1));
        END IF;

        result=coalesce(result,'{}')||response(jsonb_build_object('token',(SELECT csrf FROM sessions WHERE
            id=sid)));

    ELSIF path='/api/auth/register' AND method='POST' THEN
        PERFORM password_valid(b->>'password');

        IF required_text(b,'email',254) !~ '^[^\s@]+@[^\s@]+\.[^\s@]+$' THEN
            PERFORM fail(400,'invalid_email');
        END IF;

        INSERT INTO users(id,email,display_name,password_hash) VALUES(portal.uuid7(),
            lower(trim(b->>'email')),required_text(b,'name',120),portal.password_hash(b->>'password'))
            RETURNING * INTO u;
        INSERT INTO organizations(id,name) VALUES(portal.uuid7(),required_text(b,'organization_name',200))
            RETURNING id INTO oid;
        INSERT INTO memberships(user_id,organization_id,all_districts) VALUES(u.id,oid,true);
        INSERT INTO membership_roles VALUES(u.id,oid,'org_admin');

        CALL audit_event(jsonb_build_object('user_id',u.id,'organization_id',oid),NULL,'organization',oid,
            'created');

        DELETE FROM sessions WHERE id=sid RETURNING sessions.return_to INTO return_to;
        result=response(me(u.id),201);
        CALL complete_signin(u.id,return_to,u.must_change_password,result);

    ELSIF path='/api/auth/login' AND method='POST' THEN
        login_email=lower(trim(b->>'email'));
        IF jsonb_typeof(b->'email') IS DISTINCT FROM 'string' OR length(login_email) NOT BETWEEN 1 AND 254
            OR jsonb_typeof(b->'password') IS DISTINCT FROM 'string' OR octet_length(b->>'password')>72 THEN
            PERFORM fail(401,'invalid_credentials');
        END IF;

        PERFORM pg_advisory_xact_lock(hashtextextended(login_email,3));
        IF (SELECT count(*) FROM login_attempts WHERE email=login_email AND attempted_at>now()-interval
            '5 minutes')>=15 THEN
            result=response(jsonb_build_object('error',jsonb_build_object('code','rate_limited')),429);
            RETURN;
        END IF;

        -- Serialize session issuance and rehash with password changes and revocation.
        SELECT * INTO u FROM users WHERE email=login_email AND enabled FOR NO KEY UPDATE;

        IF u.id IS NULL OR NOT portal.password_matches(b->>'password',u.password_hash)
            THEN
            INSERT INTO login_attempts(email) VALUES(login_email);

            result=response(jsonb_build_object('error',jsonb_build_object('code','invalid_credentials',
                'message','Неверный email или пароль')),401);
            RETURN;
        END IF;

        IF portal.password_needs_rehash(u.password_hash) THEN
            UPDATE users SET password_hash=portal.password_hash(b->>'password') WHERE id=u.id;
        END IF;

        DELETE FROM sessions WHERE id=sid RETURNING sessions.return_to INTO return_to;
        DELETE FROM login_attempts WHERE email=login_email;
        result=response(me(u.id));
        CALL complete_signin(u.id,return_to,u.must_change_password,result);

    ELSIF path='/api/auth/reset' AND method='POST' THEN
        PERFORM password_valid(b->>'new_password');

        code_digest=hash(b->>'code');
        owner_code=coalesce(b->>'code','') ~ '^owner-[0-9a-f]{64}$';
        IF owner_code THEN
            SELECT user_id INTO target FROM owner_recovery_codes WHERE code_hash=code_digest;
        ELSE
            SELECT user_id INTO target FROM password_reset_codes WHERE code_hash=code_digest AND used_at
                IS NULL AND expires_at>now();
        END IF;
        PERFORM 1 FROM users WHERE id=target AND enabled FOR UPDATE;
        IF NOT FOUND THEN
            PERFORM fail(400,'invalid_code');
        END IF;

        IF owner_code THEN
            PERFORM 1 FROM owner_recovery_codes WHERE user_id=target AND code_hash=code_digest;
            IF NOT FOUND THEN
                PERFORM fail(400,'invalid_code');
            END IF;
        ELSE
            SELECT * INTO reset FROM password_reset_codes WHERE user_id=target AND code_hash=code_digest AND
                used_at IS NULL AND expires_at>now() FOR UPDATE;
            IF NOT FOUND THEN
                PERFORM fail(400,'invalid_code');
            END IF;
            IF (SELECT count(*) FROM memberships WHERE user_id=target)<>1 OR NOT EXISTS(SELECT 1 FROM memberships
                WHERE user_id=target AND organization_id=reset.organization_id) THEN
                PERFORM fail(409,'shared_account');
            END IF;
            issuer=member(reset.issued_by,reset.organization_id);
            PERFORM admin(issuer);
        END IF;

        UPDATE users SET password_hash=portal.password_hash(b->>'new_password'),must_change_password=false,
            updated_at=now() WHERE id=target;
        CALL invalidate_user_credentials(target);
        IF NOT owner_code THEN
            CALL audit_event(issuer,NULL,'user',target,'password_reset');
        END IF;
        result=response('{"ok":true}');

    ELSE
        IF uid IS NULL THEN
            PERFORM fail(401,'unauthorized');
        END IF;

        IF path='/api/me' AND method='GET' THEN
            result=response(me(uid));

        ELSIF path='/api/auth/logout' AND method='POST' THEN
            DELETE FROM sessions WHERE id=sid;

            result=response('{"ok":true}')||jsonb_build_object('cookie',
                'BLACKOUT_SESSION=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0');

        ELSIF path='/api/auth/recovery-code' AND method='POST' THEN
            CALL replace_owner_recovery_code(uid,b->>'current_password',result);

        ELSIF path='/api/auth/password' AND method='POST' THEN
            PERFORM password_valid(b->>'new_password');

            SELECT * INTO u FROM users WHERE id=uid FOR UPDATE;

            IF NOT portal.password_matches(b->>'current_password',u.password_hash) THEN
                PERFORM fail(403,'invalid_password');
            END IF;

            SELECT s.return_to INTO return_to FROM sessions s WHERE s.id=sid AND s.user_id=uid AND s.expires_at>now() FOR UPDATE;
            IF NOT FOUND THEN
                PERFORM fail(401,'unauthorized');
            END IF;
            UPDATE users SET password_hash=portal.password_hash(b->>'new_password'),
                must_change_password=false,updated_at=now() WHERE id=uid;
            CALL invalidate_user_credentials(uid);

            result=response('{"ok":true}');
            CALL complete_signin(uid,return_to,false,result);

        ELSIF path='/api/sessions' AND method='GET' THEN
            SELECT response(jsonb_build_object('items',coalesce(jsonb_agg(jsonb_build_object('id',id,
                'creation_time',extract(epoch FROM created_at)*1000,'last_access_time',extract(epoch FROM
                last_access_at)*1000,'expiry_time',extract(epoch FROM expires_at)*1000)),'[]'))) INTO result
                FROM sessions WHERE user_id=uid AND expires_at>now();

        ELSIF path ~ '^/api/sessions/[0-9a-f-]+$' AND method='DELETE' THEN
            DELETE FROM sessions WHERE id=split_part(path,'/',4)::uuid AND user_id=uid;

            result=response('{"ok":true}');

        ELSIF path ~ '^/api/members/[0-9a-f-]+/reset$' AND method='POST' THEN
            m=member(uid,(req#>>'{headers,x-organization-id}')::uuid);
            PERFORM admin(m);
            target=split_part(path,'/',4)::uuid;
            PERFORM 1 FROM users WHERE id=target FOR UPDATE;

            IF NOT EXISTS(SELECT 1 FROM memberships WHERE user_id=target AND
                organization_id=(m->>'organization_id')::uuid) THEN
                PERFORM fail(404,'not_found');
            END IF;

            IF (SELECT count(*) FROM memberships WHERE user_id=target)<>1 THEN
                PERFORM fail(409,'shared_account');
            END IF;

            UPDATE password_reset_codes SET used_at=now() WHERE user_id=target AND used_at IS NULL;
            code=token();
            INSERT INTO password_reset_codes(organization_id,user_id,issued_by,code_hash,expires_at)
                VALUES((m->>'organization_id')::uuid,target,uid,hash(code),now()+interval '15 minutes');

            CALL audit_event(m,NULL,'user',target,'reset_requested');
            result=response(jsonb_build_object('code',code,'expires_in',900),201);

        ELSE
            PERFORM fail(404,'not_found');
        END IF;
    END IF;
END $$;
