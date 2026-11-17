CREATE OR REPLACE PROCEDURE telemetry_request(m jsonb, req jsonb, INOUT result jsonb) LANGUAGE plpgsql AS $$
DECLARE
    b jsonb=req->'body';
    oid uuid=(m->>'organization_id')::uuid;
    did uuid;

BEGIN
    IF req->>'path'='/api/telemetry' AND req->>'method'='GET' THEN
        SELECT response(jsonb_build_object('items',coalesce(jsonb_agg(row),'[]'))) INTO result FROM (SELECT
            to_jsonb(t)||jsonb_build_object('stale',received_at<now()-interval '30 seconds' OR
            measured_at<now()-interval '30 seconds') row FROM telemetry_current t WHERE organization_id=oid
            AND visible(m,district_id) ORDER BY asset_id,source_id LIMIT 1000) s;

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
