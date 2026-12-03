GRANT USAGE ON SCHEMA public TO @api@, @ingest@;
GRANT SELECT ON schema_migrations, telemetry_history, telemetry_aggregates TO @api@;
GRANT INSERT ON telemetry_history TO @ingest@;
GRANT SELECT, INSERT, DELETE ON telemetry_receipts TO @ingest@;
GRANT SELECT, INSERT, UPDATE, DELETE ON telemetry_aggregates TO @ingest@;
GRANT SELECT(received_at), DELETE ON telemetry_history_default TO @ingest@;
GRANT EXECUTE ON FUNCTION portal_maintain_history_partitions(integer) TO @ingest@;
