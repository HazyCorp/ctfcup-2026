CREATE OR REPLACE PROCEDURE restoration_request(m jsonb, req jsonb, OUT result jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    command_id uuid;
    digest text;
    previous restoration_commands;
    oid uuid=(m->>'organization_id')::uuid;
    uid uuid=(m->>'user_id')::uuid;
    compact boolean=coalesce(req#>>'{query,view}'='compact',false);

BEGIN
    IF req->>'method' IN ('GET','HEAD') THEN
        -- Detail, analysis, report, export and overview assemble several statements.
        -- Share the writer's organization lock for the complete read.
        IF req->>'path' LIKE '/api/restoration/plans/%' OR req->>'path'='/api/restoration/overview' THEN
            PERFORM pg_advisory_xact_lock_shared(hashtextextended(oid::text,20261116));
        END IF;
        IF compact THEN
            m=m||'{"_response_view":"compact"}'::jsonb;
        END IF;
        CALL restoration_route(m,req,result);
        RETURN;
    END IF;

    IF jsonb_typeof(req->'body') IS DISTINCT FROM 'object' OR req#>>'{body,command_id}' IS NULL THEN
        PERFORM fail(400,'command_id_required','Для изменения необходим идентификатор команды');
    END IF;

    command_id=(req#>>'{body,command_id}')::uuid;
    digest=hash(jsonb_build_object('method',req->>'method','path',req->>'path','body',req->'body')::text);

    IF compact THEN
        -- Presentation is part of command identity: replay returns precisely the
        -- original representation, never a newly read version of the object.
        digest=hash(digest||':compact');
        m=m||'{"_response_view":"compact"}'::jsonb;
    END IF;

    -- Bounded serial execution inside an organization protects graph edits,
    -- resource bookings and multi-warehouse transfers from write skew.
    PERFORM pg_advisory_xact_lock(hashtextextended(oid::text,20261116));

    SELECT * INTO previous FROM restoration_commands c
      WHERE c.organization_id=oid AND c.actor_id=uid AND c.command_id=command_id;

    IF FOUND THEN
        IF previous.request_hash<>digest THEN
            PERFORM fail(409,'command_conflict',
            'Идентификатор уже использован для другой команды');
        END IF;

        IF previous.response#>>'{body,district_id}' IS NOT NULL THEN
            PERFORM district(m,(previous.response#>>'{body,district_id}')::uuid);

        ELSIF req->>'path'='/api/restoration/stock' THEN
            PERFORM restoration_entity(m,'warehouses',(req#>>'{body,warehouse_id}')::uuid);

        ELSE
            PERFORM fail(409,'command_scope_unknown');
        END IF;

        result=previous.response;
        RETURN;
    END IF;

    CALL restoration_route(m,req,result);
    INSERT INTO restoration_commands(organization_id,actor_id,command_id,request_hash,response)
      VALUES(oid,uid,command_id,digest,result);
END $$;
