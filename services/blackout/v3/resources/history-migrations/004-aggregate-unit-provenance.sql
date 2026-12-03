ALTER TABLE telemetry_aggregates ADD COLUMN unit_verified boolean NOT NULL DEFAULT true;

-- The original aggregate table had no unit. Older migrations labelled buckets
-- from a current projection that could describe a different measurement.
UPDATE telemetry_aggregates a SET unit_verified=false
FROM legacy_aggregate_receipts r
WHERE (a.asset_id,a.source_id,a.interval_kind,a.bucket,a.unit)=
      (r.asset_id,r.source_id,r.interval_kind,r.bucket,r.unit);
