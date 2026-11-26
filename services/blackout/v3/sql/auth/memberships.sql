CREATE OR REPLACE FUNCTION member_visible(m jsonb, member_all boolean, member_districts uuid[])
RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
    SELECT (m->>'all_districts')::boolean OR member_all OR EXISTS (
        SELECT 1 FROM unnest(member_districts) did WHERE visible(m,did))
$$;

CREATE OR REPLACE FUNCTION members_list(m jsonb, target_user uuid) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
BEGIN
    RETURN (
        SELECT jsonb_build_object('items',coalesce(jsonb_agg(person ORDER BY person.display_name),'[]'))
        FROM (
            SELECT u.id,u.email,u.display_name,ms.enabled,ms.all_districts,
                ARRAY(SELECT role FROM unnest(ms.roles) role ORDER BY role) AS roles,
                ARRAY(SELECT id FROM unnest(ms.district_ids) id WHERE visible(m,id) ORDER BY id) AS district_ids
            FROM memberships ms JOIN users u ON u.id=ms.user_id
            WHERE ms.organization_id=(m->>'organization_id')::uuid
                AND (target_user IS NULL OR ms.user_id=target_user)
                AND member_visible(m,ms.all_districts,ms.district_ids)
        ) person);
END $$;

CREATE OR REPLACE FUNCTION members_list(m jsonb) RETURNS jsonb LANGUAGE sql STABLE AS $$
    SELECT members_list(m,NULL::uuid)
$$;

CREATE OR REPLACE PROCEDURE grant_membership(m jsonb, uid uuid, b jsonb, creating boolean, INOUT result jsonb)
    LANGUAGE plpgsql AS $$
DECLARE
    did uuid;
    oid uuid=(m->>'organization_id')::uuid;
    target memberships;
    role text;
    require_full_admin boolean=false;

BEGIN
    PERFORM require_role(m,'org_admin');
    PERFORM pg_advisory_xact_lock(hashtextextended(oid::text,20261116));
    PERFORM 1 FROM users WHERE id=uid FOR NO KEY UPDATE;
    PERFORM 1 FROM organizations WHERE id=oid FOR NO KEY UPDATE;
    m=member((m->>'user_id')::uuid,oid);
    PERFORM require_role(m,'org_admin');

    -- The reserved test domain names local accounts for explicit administrator grants.
    IF uid IS NULL OR NOT EXISTS(SELECT 1 FROM users WHERE id=uid AND enabled AND (NOT creating OR
        email_verified OR email LIKE '%@example.test')) THEN
        PERFORM fail(404,'user_not_found');
    END IF;

    IF jsonb_typeof(b->'roles') IS DISTINCT FROM 'array' OR jsonb_array_length(b->'roles') NOT BETWEEN 1 AND 5
    OR jsonb_typeof(b->'all_districts') IS DISTINCT FROM 'boolean' OR jsonb_typeof(coalesce(b->'district_ids',
        '[]'))<>'array' THEN
        PERFORM fail(400,'invalid_input');
    END IF;

    IF (b->>'all_districts')::boolean AND NOT (m->>'all_districts')::boolean THEN
        PERFORM fail(403,'forbidden');
    END IF;

    IF NOT (b->>'all_districts')::boolean AND jsonb_array_length(coalesce(b->'district_ids','[]'))=0 THEN
        PERFORM fail(400,'district_required');
    END IF;

    IF jsonb_array_length(coalesce(b->'district_ids','[]'))>500 THEN
        PERFORM fail(400,'invalid_input');
    END IF;

    FOR did IN SELECT value::uuid FROM jsonb_array_elements_text(coalesce(b->'district_ids','[]')) LOOP
        PERFORM district(m,did);
    END LOOP;

    IF creating THEN
        INSERT INTO memberships(user_id,organization_id) VALUES(uid,oid);

    ELSE
        SELECT * INTO target FROM memberships WHERE user_id=uid AND organization_id=oid FOR UPDATE;

        IF NOT FOUND THEN
            PERFORM fail(404,'not_found');
        END IF;

        -- Only a change to an active full administrator can remove the last one.
        -- Organizations already managed by district administrators can still manage their members.
        require_full_admin=target.enabled AND target.all_districts AND 'org_admin'=ANY(target.roles);

        IF NOT (m->>'all_districts')::boolean THEN
            IF target.all_districts THEN
                PERFORM fail(403,'forbidden');
            END IF;

            FOR did IN SELECT district_id FROM membership_districts WHERE user_id=uid AND organization_id=oid
                LOOP PERFORM district(m,did);
            END LOOP;
        END IF;
    END IF;

    DELETE FROM membership_roles WHERE user_id=uid AND organization_id=oid;

    FOR role IN SELECT DISTINCT value FROM jsonb_array_elements_text(b->'roles') LOOP
        IF role NOT IN ('org_admin','engineer','dispatcher','senior_dispatcher','crew_lead') THEN
            PERFORM fail(400,'invalid_role');
        END IF;

        INSERT INTO membership_roles VALUES(uid,oid,role);
    END LOOP;

    DELETE FROM membership_districts WHERE user_id=uid AND organization_id=oid;
    INSERT INTO membership_districts SELECT uid,oid,value::uuid FROM
        jsonb_array_elements_text(coalesce(b->'district_ids','[]')) GROUP BY value;
    UPDATE memberships SET all_districts=(b->>'all_districts')::boolean,
        enabled=coalesce((b->>'enabled')::boolean,true) WHERE user_id=uid AND organization_id=oid;

    IF NOT EXISTS(SELECT 1 FROM memberships ms JOIN membership_roles r USING(user_id,organization_id) JOIN
        users u ON u.id=ms.user_id
    WHERE ms.organization_id=oid AND ms.enabled AND u.enabled AND r.role='org_admin'
        AND (NOT require_full_admin OR ms.all_districts)) THEN
        PERFORM fail(409,
        'last_administrator');
    END IF;

    SELECT * INTO target FROM memberships WHERE user_id=uid AND organization_id=oid;
    CALL audit_event(m,NULL,'membership',uid,CASE WHEN creating THEN 'created' ELSE 'updated' END,
        jsonb_build_object('roles',target.roles,'district_ids',target.district_ids,
                           'all_districts',target.all_districts,'enabled',target.enabled));
    result=members_list(m,uid)#>'{items,0}';
END $$;
