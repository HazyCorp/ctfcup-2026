-- Both dispatchers claim their own destination in creation order, without
-- repeatedly sorting the entire notification backlog for a single command.
CREATE INDEX outbox_destination_pending_idx ON outbox (destination,created_at,id)
WHERE delivered_at IS NULL;
