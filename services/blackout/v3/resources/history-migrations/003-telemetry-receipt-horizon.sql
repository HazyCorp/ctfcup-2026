ALTER TABLE telemetry_receipts ADD COLUMN measured_at timestamptz;
UPDATE telemetry_receipts SET measured_at=(payload->>'measured-at')::timestamptz;

-- Raw projections can outlive the old receipt, especially in the final
-- retained partition. They do not preserve incident metadata or source quality.
ALTER TABLE telemetry_receipts ALTER COLUMN payload_hash DROP NOT NULL;
ALTER TABLE telemetry_receipts ADD CHECK (legacy OR payload_hash IS NOT NULL);
INSERT INTO telemetry_receipts(event_id,organization_id,received_at,measured_at,payload,legacy)
SELECT t.event_id,t.organization_id,t.received_at,t.measured_at,jsonb_build_object(
  'event-id',t.event_id,'organization-id',t.organization_id,'district-id',t.district_id,'asset-id',t.asset_id,
  'source-id',t.source_id,'epoch',t.epoch,'sequence',t.sequence,'measured-at',t.measured_at,
  'received-at',t.received_at,'value',t.value,'unit',t.unit,'quality',t.quality),true
FROM telemetry_history t WHERE NOT EXISTS (SELECT 1 FROM telemetry_receipts r WHERE r.event_id=t.event_id)
ORDER BY t.received_at ON CONFLICT DO NOTHING;
ALTER TABLE telemetry_receipts ALTER COLUMN measured_at SET NOT NULL;
