CREATE OR REPLACE PROCEDURE ingest_telemetry(b jsonb, from_simulator boolean) LANGUAGE plpgsql AS $$
DECLARE
    eid uuid=(b->>'event_id')::uuid;
    oid uuid=(b->>'organization_id')::uuid;
    did uuid=(b->>'district_id')::uuid;
    aid uuid=(b->>'asset_id')::uuid;
    source text=b->>'source_id';
    epoch bigint=(b->>'epoch')::bigint;
    seq bigint=(b->>'sequence')::bigint;
    measured timestamptz=(b->>'measured_at')::timestamptz;
    n float8=(b->>'value')::float8;
    unit text=b->>'unit';
    quality text=b->>'quality';
    old jsonb;
    kind text;
    rank integer;
    incident_id uuid;

BEGIN
    IF (oid='00000000-0000-4000-8000-000000000002' AND source='simulator')
        IS DISTINCT FROM from_simulator THEN
        PERFORM fail(403,'forbidden');
    END IF;

    IF NOT EXISTS(SELECT 1 FROM assets a JOIN telemetry_sources s USING(organization_id,district_id) WHERE
        a.id=aid AND a.organization_id=oid AND a.district_id=did AND s.source_id=source AND s.enabled) THEN
        PERFORM fail(404,'invalid_telemetry_source');
    END IF;

    INSERT INTO telemetry_receipts(event_id,payload,measured_hour)
    VALUES(eid,b,date_trunc('hour',measured)) ON CONFLICT DO NOTHING;

    IF NOT FOUND THEN
        SELECT payload INTO old FROM telemetry_receipts WHERE event_id=eid;

        IF old ? '_projection_only' THEN
            IF NOT b @> (old-'_projection_only') THEN
                PERFORM fail(409,'event_conflict');
            END IF;
        ELSIF old<>b THEN
            PERFORM fail(409,'event_conflict');
        END IF;

        RETURN;
    END IF;

    IF measured>now()+interval '5 minutes' THEN
        quality='invalid';
    END IF;

    INSERT INTO telemetry_history VALUES(eid,oid,did,source,aid,epoch,seq,measured,now(),n,unit,quality);
    rank=CASE quality WHEN 'good' THEN 0 WHEN 'uncertain' THEN 1 WHEN 'bad' THEN 2 ELSE 3 END;
    FOREACH kind IN ARRAY ARRAY['minute','hour'] LOOP
        INSERT INTO telemetry_aggregates(organization_id,asset_id,source_id,interval_kind,bucket,sample_count,
            sum_value,min_value,max_value,unit,quality_rank)
        VALUES(oid,aid,source,kind,date_trunc(kind,measured),1,n,n,n,unit,rank)
        ON CONFLICT ON CONSTRAINT telemetry_aggregates_pkey DO UPDATE SET
            sample_count=telemetry_aggregates.sample_count+1,
        sum_value=telemetry_aggregates.sum_value+excluded.sum_value,
            min_value=least(telemetry_aggregates.min_value,excluded.min_value),
            max_value=greatest(telemetry_aggregates.max_value,excluded.max_value),
            quality_rank=greatest(telemetry_aggregates.quality_rank,excluded.quality_rank);
    END LOOP;

    INSERT INTO telemetry_current VALUES(eid,oid,did,source,aid,epoch,seq,measured,now(),n,unit,quality)
    ON CONFLICT(asset_id,source_id) DO UPDATE SET event_id=excluded.event_id,epoch=excluded.epoch,
        sequence=excluded.sequence,measured_at=excluded.measured_at,received_at=excluded.received_at,
        value=excluded.value,unit=excluded.unit,quality=excluded.quality
    WHERE (excluded.epoch,excluded.sequence)>(telemetry_current.epoch,telemetry_current.sequence);

    IF from_simulator AND quality='good' AND b ? 'incident' THEN
        INSERT INTO incidents(id,organization_id,district_id,asset_id,title,description,priority,author_id,
            source_event_id)
        VALUES(portal.uuid7(),oid,did,aid,b#>>'{incident,title}',b#>>'{incident,description}',
            b#>>'{incident,priority}','00000000-0000-4000-8000-000000000900',eid)
        ON CONFLICT(source_event_id) DO NOTHING RETURNING id INTO incident_id;

        IF incident_id IS NOT NULL THEN
            CALL audit_event(jsonb_build_object('organization_id',oid,'user_id',
                '00000000-0000-4000-8000-000000000900'),did,'incident',incident_id,'detected');
        END IF;
    END IF;
END $$;

CREATE OR REPLACE PROCEDURE ingest_telemetry(b jsonb) LANGUAGE plpgsql AS $$
BEGIN
    CALL ingest_telemetry(b,false);
END $$;
