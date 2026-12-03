CREATE OR REPLACE PROCEDURE simulate() LANGUAGE plpgsql AS $$
DECLARE
    a record;
    s telemetry_sources;
    p jsonb;
    seq bigint;
    switch_open boolean;

BEGIN
    FOR s IN SELECT * FROM telemetry_sources WHERE source_id='simulator' AND
        organization_id='00000000-0000-4000-8000-000000000002' AND enabled FOR UPDATE LOOP
        FOR a IN SELECT id,type,count(*) OVER () AS asset_count FROM assets
            WHERE organization_id=s.organization_id AND district_id=s.district_id
            ORDER BY id LOOP
            UPDATE telemetry_sources SET last_sequence=last_sequence+1,updated_at=now() WHERE
                organization_id=s.organization_id AND district_id=s.district_id AND source_id=s.source_id
                RETURNING last_sequence INTO seq;
            switch_open=a.type='switch' AND ((seq-1)/a.asset_count)%150<10;
            p=jsonb_build_object('event_id',portal.uuid7(),'organization_id',s.organization_id,
                'district_id',s.district_id,'source_id',s.source_id,'asset_id',a.id,'epoch',s.epoch,
                'sequence',seq,'measured_at',now(),
                'value',CASE WHEN a.type='switch' THEN CASE WHEN switch_open THEN 0 ELSE 1 END
                             ELSE round((10+sin(seq::float8/20)*0.4)::numeric,3) END,
                'unit',CASE WHEN a.type='switch' THEN 'state' ELSE 'kV' END,'quality','good');

            IF switch_open AND NOT EXISTS (SELECT FROM telemetry_current
                WHERE asset_id=a.id AND source_id=s.source_id AND unit='state' AND value=0) THEN
                p=p||jsonb_build_object('incident',jsonb_build_object('title','Автоматическое отключение',
                    'description','Встроенный симулятор зафиксировал отключение аппарата.','priority','high'));
            END IF;

            CALL ingest_telemetry(p,true);
        END LOOP;
    END LOOP;
END $$;
