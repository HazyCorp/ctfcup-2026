CREATE OR REPLACE PROCEDURE simulate() LANGUAGE plpgsql AS $$
DECLARE
    a assets;
    s telemetry_sources;
    p jsonb;
    seq bigint;

BEGIN
    FOR s IN SELECT * FROM telemetry_sources WHERE source_id='simulator' AND
        organization_id='00000000-0000-4000-8000-000000000002' AND enabled FOR UPDATE LOOP
        FOR a IN SELECT * FROM assets WHERE organization_id=s.organization_id AND district_id=s.district_id
            ORDER BY id LOOP
            UPDATE telemetry_sources SET last_sequence=last_sequence+1,updated_at=now() WHERE
                organization_id=s.organization_id AND district_id=s.district_id AND source_id=s.source_id
                RETURNING last_sequence INTO seq;
            p=jsonb_build_object('event_id',portal.uuid7(),'organization_id',s.organization_id,
                'district_id',s.district_id,'source_id',s.source_id,'asset_id',a.id,'epoch',s.epoch,
                'sequence',seq,'measured_at',now(),'value',round((10+sin(seq::float8/20)*0.4)::numeric,3),
                'unit','kV','quality','good');

            IF seq%300=0 THEN
                p=p||jsonb_build_object('incident',jsonb_build_object('title','Отклонение напряжения',
                    'description','Автоматическое наблюдение симулятора','priority','normal'));
            END IF;

            CALL ingest_telemetry(p,true);
        END LOOP;
    END LOOP;
END $$;
