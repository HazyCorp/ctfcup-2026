CREATE TABLE telemetry_receipts (
 event_id uuid PRIMARY KEY, organization_id uuid NOT NULL, received_at timestamptz NOT NULL,
 payload jsonb NOT NULL, payload_hash char(64) NOT NULL, legacy boolean NOT NULL DEFAULT false
);
CREATE INDEX telemetry_receipts_received_idx ON telemetry_receipts(received_at);
CREATE TABLE telemetry_history (
 event_id uuid NOT NULL, organization_id uuid NOT NULL, district_id uuid NOT NULL, source_id text NOT NULL, asset_id uuid NOT NULL,
 epoch bigint NOT NULL CHECK(epoch>=0), sequence bigint NOT NULL CHECK(sequence>=0),
 measured_at timestamptz NOT NULL, received_at timestamptz NOT NULL, value double precision NOT NULL,
 unit text NOT NULL, quality text NOT NULL CHECK(quality IN ('good','uncertain','bad','invalid')),
 PRIMARY KEY(event_id,received_at)
) PARTITION BY RANGE(received_at);
DO $body$
DECLARE day date;
BEGIN
 FOR day IN SELECT generate_series(current_date-7,current_date+7,'1 day')::date LOOP
  EXECUTE format('CREATE TABLE telemetry_history_%s PARTITION OF telemetry_history FOR VALUES FROM (%L) TO (%L)',
   to_char(day,'YYYYMMDD'),day::timestamptz,(day+1)::timestamptz);
 END LOOP;
END $body$;
CREATE TABLE telemetry_history_default PARTITION OF telemetry_history DEFAULT;
CREATE INDEX telemetry_history_asset_time_idx ON telemetry_history(organization_id,asset_id,measured_at DESC);
CREATE TABLE telemetry_aggregates (
 organization_id uuid NOT NULL, asset_id uuid NOT NULL, source_id text NOT NULL,
 interval_kind text NOT NULL CHECK(interval_kind IN ('minute','hour')), bucket timestamptz NOT NULL, unit text NOT NULL,
 sample_count bigint NOT NULL, sum_value double precision NOT NULL, min_value double precision NOT NULL, max_value double precision NOT NULL,
 quality_rank smallint NOT NULL DEFAULT 0 CHECK(quality_rank BETWEEN 0 AND 3),
 PRIMARY KEY(asset_id,source_id,interval_kind,bucket,unit)
);
CREATE INDEX telemetry_aggregates_scope_idx ON telemetry_aggregates(organization_id,asset_id,interval_kind,bucket);
CREATE TABLE legacy_aggregate_receipts (
 asset_id uuid NOT NULL, source_id text NOT NULL, interval_kind text NOT NULL, bucket timestamptz NOT NULL,
 sample_count bigint NOT NULL, sum_value double precision NOT NULL, unit text NOT NULL,
 PRIMARY KEY(asset_id,source_id,interval_kind,bucket)
);
CREATE TABLE legacy_copy_progress (
 source text PRIMARY KEY, received_at timestamptz NOT NULL, event_id uuid NOT NULL,
 copied_count bigint NOT NULL DEFAULT 0, updated_at timestamptz NOT NULL DEFAULT now()
);
