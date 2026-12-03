-- Keep finding ready messages cheap while a destination is unavailable and
-- thousands of older messages wait for their retry time. Never discard them.
CREATE INDEX outbox_destination_available_idx
  ON outbox(destination,available_at,created_at,id) WHERE delivered_at IS NULL;
