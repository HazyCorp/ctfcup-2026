SET search_path = portal, public;

DO $$
BEGIN
    INSERT INTO schema_migrations(name) VALUES('280-telemetry-receipts.sql') ON CONFLICT DO NOTHING;
    IF NOT FOUND THEN
        RETURN;
    END IF;

    ALTER TABLE telemetry_receipts ADD COLUMN measured_hour timestamptz;
    UPDATE telemetry_receipts SET measured_hour=date_trunc('hour',(payload->>'measured_at')::timestamptz);

    -- A successfully delivered journal entry retains the complete submitted envelope.
    INSERT INTO telemetry_receipts(event_id,payload,received_at,measured_hour)
    SELECT o.id,o.payload,o.delivered_at,date_trunc('hour',(o.payload->>'measured_at')::timestamptz) FROM outbox o
    WHERE o.destination='telemetry' AND o.delivered_at IS NOT NULL AND o.last_error_code IS NULL
        AND NOT EXISTS (SELECT 1 FROM telemetry_receipts r WHERE r.event_id=o.id)
    ON CONFLICT DO NOTHING;

    -- The projections retain event identities but omit simulator incident metadata. For
    -- future measurements they also replaced the submitted quality with 'invalid'.
    -- Aggregate-only buckets contain no event IDs and cannot reconstruct missing receipts.
    INSERT INTO telemetry_receipts(event_id,payload,received_at,measured_hour)
    SELECT t.event_id,
        jsonb_build_object('_projection_only',true,'event_id',t.event_id,'organization_id',t.organization_id,
            'district_id',t.district_id,'asset_id',t.asset_id,'source_id',t.source_id,'epoch',t.epoch,
            'sequence',t.sequence,'measured_at',t.measured_at,'value',t.value,'unit',t.unit)
        || CASE WHEN t.measured_at>t.received_at+interval '5 minutes' THEN '{}'::jsonb
                ELSE jsonb_build_object('quality',t.quality) END,
        t.received_at,date_trunc('hour',t.measured_at)
    FROM (SELECT * FROM telemetry_history UNION ALL SELECT * FROM telemetry_current) t
    WHERE NOT EXISTS (SELECT 1 FROM telemetry_receipts r WHERE r.event_id=t.event_id)
    ON CONFLICT DO NOTHING;

    ALTER TABLE telemetry_receipts ALTER COLUMN measured_hour SET NOT NULL;
    CREATE INDEX telemetry_receipts_measured_hour ON telemetry_receipts(measured_hour);
END $$;
