CREATE OR REPLACE PROCEDURE approve_document(m jsonb, kind text, eid uuid, b jsonb, INOUT result jsonb)
    LANGUAGE plpgsql AS $$
DECLARE
    r jsonb;
    did uuid;

BEGIN
    IF kind='topology' THEN
        PERFORM require_role(m,'engineer');

    ELSE
        PERFORM require_role(m,'senior_dispatcher');
    END IF;

    r=entity(m,kind,eid,true);
    PERFORM version(r,b);
    did=(r->>'district_id')::uuid;

    IF kind='topology' THEN
        PERFORM 1 FROM districts WHERE id=did FOR UPDATE;

        IF r->>'status'<>'draft' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        r=validated_document(m,kind,did,r);
        UPDATE topology_versions SET status='superseded'
            WHERE organization_id=(m->>'organization_id')::uuid
              AND district_id=did AND status='published';
        UPDATE topology_versions SET status='published',published_at=now(),version=topology_versions.version+1,
            nodes=r->'nodes',edges=r->'edges'
            WHERE id=eid RETURNING to_jsonb(topology_versions) INTO result;

    ELSIF kind='switching' THEN
        IF r->>'author_id'=m->>'user_id' THEN
            PERFORM fail(403,'same_author');
        END IF;

        IF r->>'status'<>'draft' OR r->>'pending_command' IS NOT NULL THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        UPDATE switching_programs SET status='approved',approved_version=switching_programs.version,
            approved_by=(m->>'user_id')::uuid,approved_at=now(),updated_at=now() WHERE id=eid RETURNING
            to_jsonb(switching_programs) INTO result;

    ELSIF kind='shift' THEN
        IF r->>'outgoing_user_id'=m->>'user_id' THEN
            PERFORM fail(403,'same_user');
        END IF;

        IF r->>'status'<>'pending' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        UPDATE shifts SET incoming_user_id=(m->>'user_id')::uuid,status='accepted',accepted_at=now(),
            version=shifts.version+1 WHERE id=eid RETURNING to_jsonb(shifts) INTO result;
    END IF;

    CALL audit_event(m,did,kind,eid,CASE kind WHEN 'topology' THEN 'published' WHEN 'switching' THEN
        'approved' ELSE 'accepted' END);
END $$;
