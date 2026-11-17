-- Existing per-entity Temporal histories keep their destination and identifiers.
ALTER TABLE outbox DROP CONSTRAINT outbox_destination_check;
ALTER TABLE outbox ADD CONSTRAINT outbox_destination_check
  CHECK(destination IN ('nats','temporal','stream'));

CREATE TABLE workflow_stream_entities (
  workflow_id text PRIMARY KEY,
  organization_id uuid NOT NULL REFERENCES organizations(id),
  district_id uuid NOT NULL,
  stream_id integer GENERATED ALWAYS AS (get_byte(uuid_send(organization_id),15) % 16) STORED,
  payload jsonb NOT NULL,
  terminal boolean NOT NULL DEFAULT false,
  next_reminder_at timestamptz NOT NULL DEFAULT now()+interval '15 minutes',
  reminder_sequence bigint NOT NULL DEFAULT 0,
  FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE INDEX workflow_stream_active_idx ON workflow_stream_entities(stream_id,next_reminder_at)
  WHERE NOT terminal;
CREATE INDEX outbox_stream_workflow_pending_idx
  ON outbox ((payload->>'workflow_id'),created_at,id)
  WHERE destination='stream' AND delivered_at IS NULL;
CREATE INDEX outbox_stream_organization_pending_idx ON outbox(organization_id,available_at)
  WHERE destination='stream' AND delivered_at IS NULL;
