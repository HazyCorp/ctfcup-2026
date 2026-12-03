CREATE TABLE telemetry_sources (
 organization_id uuid NOT NULL, district_id uuid NOT NULL, source_id text NOT NULL,
 epoch bigint NOT NULL DEFAULT 1 CHECK(epoch>=0), last_sequence bigint NOT NULL DEFAULT 0 CHECK(last_sequence>=0),
 enabled boolean NOT NULL DEFAULT true, updated_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(organization_id,district_id,source_id),
 FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE TABLE telemetry_history (
 event_id uuid NOT NULL, organization_id uuid NOT NULL, district_id uuid NOT NULL, source_id text NOT NULL, asset_id uuid NOT NULL,
 epoch bigint NOT NULL CHECK(epoch>=0), sequence bigint NOT NULL CHECK(sequence>=0),
 measured_at timestamptz NOT NULL, received_at timestamptz NOT NULL, value double precision NOT NULL,
 unit text NOT NULL, quality text NOT NULL CHECK(quality IN ('good','uncertain','bad','invalid')),
 PRIMARY KEY(event_id,received_at),
 FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id),
 FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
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
CREATE INDEX telemetry_history_asset_time_idx ON telemetry_history(organization_id,asset_id,received_at DESC);
CREATE TABLE telemetry_current (
 event_id uuid NOT NULL, organization_id uuid NOT NULL, district_id uuid NOT NULL, source_id text NOT NULL, asset_id uuid NOT NULL,
 epoch bigint NOT NULL, sequence bigint NOT NULL, measured_at timestamptz NOT NULL, received_at timestamptz NOT NULL,
 value double precision NOT NULL, unit text NOT NULL, quality text NOT NULL,
 PRIMARY KEY(asset_id,source_id), FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id),
 FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE INDEX telemetry_current_district_idx ON telemetry_current(organization_id,district_id);
CREATE TABLE telemetry_aggregates (
 organization_id uuid NOT NULL, asset_id uuid NOT NULL, source_id text NOT NULL, interval_kind text NOT NULL CHECK(interval_kind IN ('minute','hour')),
 bucket timestamptz NOT NULL, sample_count bigint NOT NULL, sum_value double precision NOT NULL, min_value double precision NOT NULL, max_value double precision NOT NULL,
 PRIMARY KEY(asset_id,source_id,interval_kind,bucket), FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id)
);
