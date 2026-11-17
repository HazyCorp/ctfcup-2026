CREATE OR REPLACE FUNCTION members_list(m jsonb) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
BEGIN
    RETURN (
    SELECT jsonb_build_object('items',coalesce(jsonb_agg(row ORDER BY row->>'display_name'),'[]')) FROM (
    SELECT jsonb_build_object('id',u.id,'email',u.email,'display_name',u.display_name,'enabled',ms.enabled,
        'all_districts',ms.all_districts,
    'roles',(SELECT coalesce(jsonb_agg(role ORDER BY role),'[]') FROM membership_roles WHERE user_id=u.id AND
        organization_id=ms.organization_id),
    'district_ids',(SELECT coalesce(jsonb_agg(district_id ORDER BY district_id),'[]') FROM
        membership_districts WHERE user_id=u.id AND organization_id=ms.organization_id)) row
    FROM memberships ms JOIN users u ON u.id=ms.user_id WHERE ms.organization_id=(m->>'organization_id')::uuid
    AND ((m->>'all_districts')::boolean OR ms.all_districts OR EXISTS(SELECT 1 FROM membership_districts md
        WHERE md.user_id=u.id AND md.organization_id=ms.organization_id AND visible(m,md.district_id)))
    ) q);
END $$;

CREATE OR REPLACE PROCEDURE grant_membership(m jsonb, uid uuid, b jsonb, creating boolean, INOUT result jsonb)
    LANGUAGE plpgsql AS $$
DECLARE
    did uuid;
    oid uuid=(m->>'organization_id')::uuid;
    target memberships;
    role text;

BEGIN
    PERFORM require_role(m,'org_admin');
    PERFORM 1 FROM users WHERE id=uid FOR NO KEY UPDATE;
    PERFORM 1 FROM organizations WHERE id=oid FOR NO KEY UPDATE;
    m=member((m->>'user_id')::uuid,oid);
    PERFORM require_role(m,'org_admin');

    IF uid IS NULL OR NOT EXISTS(SELECT 1 FROM users WHERE id=uid AND enabled AND (NOT creating OR
        email_verified)) THEN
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
    WHERE ms.organization_id=oid AND ms.enabled AND u.enabled AND r.role='org_admin') THEN
        PERFORM fail(409,
        'last_administrator');
    END IF;

    CALL audit_event(m,NULL,'membership',uid,CASE WHEN creating THEN 'created' ELSE 'updated' END,b-'email');
    SELECT r INTO result FROM jsonb_array_elements(members_list(m)->'items') r WHERE r->>'id'=uid::text;
END $$;
