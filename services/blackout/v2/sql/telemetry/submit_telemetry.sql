CREATE OR REPLACE PROCEDURE submit_telemetry(oid uuid, b jsonb, INOUT result jsonb) LANGUAGE plpgsql AS $$
DECLARE
    eid uuid=(b->>'event_id')::uuid;
    did uuid=(b->>'district_id')::uuid;
    aid uuid=(b->>'asset_id')::uuid;
    p jsonb;
    old jsonb;
    n double precision;
    measured timestamptz;

BEGIN
    IF eid IS NULL OR did IS NULL OR aid IS NULL OR coalesce(b->>'source_id','') !~ '^[A-Za-z0-9_-]{1,64}$'
    OR jsonb_typeof(b->'value') IS DISTINCT FROM 'number' OR jsonb_typeof(b->'epoch') IS DISTINCT FROM
        'number' OR jsonb_typeof(b->'sequence') IS DISTINCT FROM 'number'
    OR coalesce(b->>'epoch','') !~ '^[0-9]+$' OR coalesce(b->>'sequence','') !~ '^[0-9]+$'
    OR jsonb_typeof(b->'unit') IS DISTINCT FROM 'string' OR length(b->>'unit')>32 OR coalesce(b->>'quality',
        '') NOT IN ('good','uncertain','bad','invalid') THEN
        PERFORM fail(400,'invalid_telemetry');
    END IF;

    n=(b->>'value')::double precision;
    measured=(b->>'measured_at')::timestamptz;

    IF measured IS NULL OR NOT isfinite(measured) OR n IN ('Infinity'::float8,'-Infinity'::float8,
        'NaN'::float8) THEN
        PERFORM fail(400,'invalid_telemetry');
    END IF;

    IF b->>'organization_id' IS NOT NULL AND b->>'organization_id'<>oid::text THEN
        PERFORM fail(403,'forbidden');
    END IF;

    IF oid='00000000-0000-4000-8000-000000000002' AND b->>'source_id'='simulator' THEN
        PERFORM fail(403,'forbidden');
    END IF;

    IF NOT EXISTS(SELECT 1 FROM assets a JOIN telemetry_sources s USING(organization_id,district_id) WHERE
        a.id=aid AND a.organization_id=oid AND a.district_id=did AND s.source_id=b->>'source_id' AND
        s.enabled) THEN
        PERFORM fail(404,'not_found');
    END IF;

    p=jsonb_build_object('event_id',eid,'organization_id',oid,'district_id',did,'asset_id',aid,'source_id',
        b->>'source_id','epoch',(b->>'epoch')::bigint,'sequence',(b->>'sequence')::bigint,'measured_at',
        measured,'value',n,'unit',b->>'unit','quality',b->>'quality');
    PERFORM pg_advisory_xact_lock(hashtextextended(eid::text,1));

    SELECT payload INTO old FROM outbox WHERE id=eid;

    IF old IS NOT NULL AND old<>p THEN
        PERFORM fail(409,'event_conflict');
    END IF;

    IF old IS NULL THEN
        CALL submit_event(oid,did,'telemetry',
            'telemetry.'||oid||'.'||did||'.'||(b->>'source_id'),p,eid);
    END IF;

    result=response(jsonb_build_object('event_id',eid,'status','accepted'),202);
END $$;
