SET search_path = portal, public;

DO $$
DECLARE
    stale record;
BEGIN
    INSERT INTO schema_migrations(name) VALUES('270-auth-and-switching.sql') ON CONFLICT DO NOTHING;
    IF NOT FOUND THEN
        RETURN;
    END IF;

    -- Public registration previously marked local test identities as verified.
    UPDATE users SET email_verified=false WHERE email_verified AND email LIKE '%@example.test';
    UPDATE login_attempts SET email=lower(trim(email))
        WHERE attempted_at>now()-interval '5 minutes' AND email<>lower(trim(email));

    -- Earlier versions allowed editing after a start had reserved equipment.
    -- A valid pending start is exactly one version ahead of its approved revision.
    FOR stale IN
        SELECT s.id,s.organization_id,s.district_id,c.id AS command_id
        FROM switching_programs s JOIN workflow_commands c ON c.id=s.pending_command
        WHERE c.organization_id=s.organization_id AND c.entity_type='switching' AND c.entity_id=s.id
          AND c.action='start' AND c.status='pending'
          AND (s.status<>'approved' OR to_jsonb(s.approved_version) IS DISTINCT FROM c.payload->'version'
               OR s.version IS DISTINCT FROM (c.payload->>'version')::numeric+1)
        FOR UPDATE OF s,c
    LOOP
        UPDATE workflow_commands SET status='rejected' WHERE id=stale.command_id;
        DELETE FROM asset_reservations WHERE organization_id=stale.organization_id
            AND entity_type='switching' AND entity_id=stale.id AND active;
        UPDATE switching_programs SET status='draft',approved_version=NULL,approved_by=NULL,approved_at=NULL,
            pending_command=NULL,version=version+1,updated_at=now() WHERE id=stale.id;
        CALL audit_event(jsonb_build_object('organization_id',stale.organization_id),stale.district_id,
            'switching',stale.id,'command_rejected',jsonb_build_object('command_id',stale.command_id,
            'reason','approval_version_changed'));
    END LOOP;
END $$;
