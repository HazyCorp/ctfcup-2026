CREATE OR REPLACE PROCEDURE telemetry_request(m jsonb, req jsonb, INOUT result jsonb) LANGUAGE plpgsql AS $$
DECLARE
    b jsonb=req->'body';
    oid uuid=(m->>'organization_id')::uuid;
    did uuid;
    q jsonb=req->'query';
    size integer;
    cursor_text text;
    cursor_asset uuid;
    cursor_source text;
    page jsonb;
    items jsonb;
    counts jsonb;
    attention jsonb;

BEGIN
    IF req->>'path'='/api/telemetry' AND req->>'method'='GET' THEN
        size=page_size(q,1000,1000);
        cursor_text=q->>'cursor';
        IF cursor_text IS NOT NULL THEN
            IF cursor_text !~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}[|][A-Za-z0-9_-]{1,64}$' THEN
                PERFORM fail(400,'invalid_cursor');
            END IF;
            cursor_asset=split_part(cursor_text,'|',1)::uuid;
            cursor_source=split_part(cursor_text,'|',2);
        END IF;

        SELECT coalesce(jsonb_agg(to_jsonb(r) ORDER BY r.asset_id,r.source_id),'[]') INTO items FROM (
            SELECT t.*,least(t.received_at,t.measured_at)<now()-interval '30 seconds' AS stale,
                left(a.designation,120) AS designation
            FROM telemetry_current t JOIN assets a ON a.id=t.asset_id AND a.organization_id=t.organization_id
                AND a.district_id=t.district_id
            WHERE t.organization_id=oid AND visible(m,t.district_id) AND
                (cursor_asset IS NULL OR (t.asset_id,t.source_id)>(cursor_asset,cursor_source))
            ORDER BY t.asset_id,t.source_id LIMIT size+1
        ) r;
        page=jsonb_build_object('as_of',now(),'truncated',jsonb_array_length(items)>size);
        IF jsonb_array_length(items)>size THEN
            items=items-size;
            page=page||jsonb_build_object('next_cursor',(items->-1->>'asset_id')||'|'||(items->-1->>'source_id'));
        END IF;

        IF q->>'view'='overview' THEN
            SELECT jsonb_build_object(
                'assets',(SELECT count(*) FROM assets WHERE organization_id=oid AND visible(m,district_id)),
                'incidents',(SELECT count(*) FROM incidents WHERE organization_id=oid AND visible(m,district_id)
                    AND status<>'resolved'),
                'workorders',(SELECT count(*) FROM workorders WHERE organization_id=oid AND visible(m,district_id)
                    AND status NOT IN ('closed','cancelled') AND (NOT crew_only(m) OR assignee_id=(m->>'user_id')::uuid)),
                'stale',count(*) FILTER(WHERE least(received_at,measured_at)+interval '30 seconds'<now()),
                'next_stale_at',min(least(received_at,measured_at)+interval '30 seconds') FILTER
                    (WHERE least(received_at,measured_at)+interval '30 seconds'>=now()))
            INTO counts FROM telemetry_current t WHERE t.organization_id=oid AND visible(m,t.district_id)
                AND EXISTS(SELECT 1 FROM assets a WHERE a.id=t.asset_id AND a.organization_id=t.organization_id
                    AND a.district_id=t.district_id);
            SELECT coalesce(jsonb_agg(to_jsonb(i) ORDER BY i.created_at DESC,i.id),'[]') INTO attention FROM (
                SELECT id,title,priority,status,created_at FROM incidents WHERE organization_id=oid
                    AND visible(m,district_id) AND status<>'resolved' ORDER BY created_at DESC,id LIMIT 50
            ) i;
            page=page||jsonb_build_object('counts',counts,'attention',attention);
        END IF;
        result=response(page||jsonb_build_object('items',items));

    ELSIF req->>'path'='/api/telemetry/sources' THEN
        PERFORM admin(m);

        IF req->>'method'='GET' THEN
            SELECT response(jsonb_build_object('items',coalesce(jsonb_agg(to_jsonb(s) ORDER BY district_id,
                source_id),'[]'))) INTO result FROM telemetry_sources s WHERE organization_id=oid;

        ELSIF req->>'method'='POST' THEN
            did=district(m,(b->>'district_id')::uuid);

            IF coalesce(b->>'source_id','') !~ '^[A-Za-z0-9_-]{1,64}$' THEN
                PERFORM fail(400,'invalid_source');
            END IF;

            INSERT INTO telemetry_sources(organization_id,district_id,source_id) VALUES(oid,did,
                b->>'source_id') RETURNING response(to_jsonb(telemetry_sources),201) INTO result;

            CALL audit_event(m,did,'telemetry_source',portal.uuid7(),'created',
                jsonb_build_object('source_id',b->>'source_id'));

        ELSE
            PERFORM fail(405,'method_not_allowed');
        END IF;

    ELSE
        PERFORM fail(404,'not_found');
    END IF;
END $$;
