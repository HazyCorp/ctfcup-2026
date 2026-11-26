CREATE OR REPLACE PROCEDURE restoration_request(m jsonb, req jsonb, OUT result jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    command_id uuid;
    digest text;
    previous restoration_commands;
    reply_bytes integer;
    oid uuid=(m->>'organization_id')::uuid;
    uid uuid=(m->>'user_id')::uuid;
    compact boolean=coalesce(req#>>'{query,view}'='compact',false);

BEGIN
    IF req->>'method' IN ('GET','HEAD') THEN
        -- Detail, analysis, report, export and overview assemble several statements.
        -- Share the writer's organization lock for the complete read.
        IF req->>'path' LIKE '/api/restoration/plans/%' OR req->>'path'='/api/restoration/overview' THEN
            PERFORM pg_advisory_xact_lock_shared(hashtextextended(oid::text,20261116));
            m=member(uid,oid);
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
    END IF;

    -- Bounded serial execution inside an organization protects graph edits,
    -- resource bookings and multi-warehouse transfers from write skew.
    PERFORM pg_advisory_xact_lock(hashtextextended(oid::text,20261116));
    -- Membership changes take this same lock before writing. A queued command
    -- uses the actor's current roles and districts when it reaches execution.
    m=member(uid,oid);
    IF compact THEN m=m||'{"_response_view":"compact"}'::jsonb; END IF;

    SELECT * INTO previous FROM restoration_commands c
      WHERE c.organization_id=oid AND c.actor_id=uid AND c.command_id=command_id;

    IF FOUND THEN
        IF previous.request_hash<>digest THEN
            PERFORM fail(409,'command_conflict',
            'Идентификатор уже использован для другой команды');
        END IF;

        IF previous.response IS NULL THEN
            PERFORM fail(410,'command_reply_expired','Команда уже выполнена. Обновите документ, чтобы увидеть результат.');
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
    reply_bytes=octet_length(result::text);
    IF reply_bytes>4194304 THEN
        -- Raising here rolls back the domain mutation together with its receipt.
        PERFORM fail(413,'response_too_large','Ответ слишком велик. Запросите компактный результат.');
    END IF;
    INSERT INTO restoration_commands(organization_id,actor_id,command_id,request_hash,response,response_bytes,created_at)
      VALUES(oid,uid,command_id,digest,result,reply_bytes,clock_timestamp());

    -- Only response bodies age out. The key and digest keep duplicate commands
    -- from repeating effects for the lifetime of the record.
    WITH retained AS (
        SELECT c.actor_id,c.command_id,row_number() OVER w AS n,sum(c.response_bytes) OVER w AS bytes
        FROM restoration_commands c WHERE c.organization_id=oid AND c.response IS NOT NULL
        WINDOW w AS (ORDER BY c.created_at DESC,c.actor_id,c.command_id ROWS UNBOUNDED PRECEDING)
    )
    UPDATE restoration_commands c SET response=NULL,response_bytes=NULL FROM retained r
    WHERE c.organization_id=oid AND (c.actor_id,c.command_id)=(r.actor_id,r.command_id)
        AND (r.n>128 OR r.bytes>33554432);
END $$;
