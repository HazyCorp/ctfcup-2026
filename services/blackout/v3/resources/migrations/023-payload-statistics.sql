-- Opaque documents are fetched by scalar keys, never compared as whole values.
-- Keep scalar/expression-index statistics and autovacuum enabled; skip expensive
-- sampling/sorting of serialized Spring attributes, snapshots and message bodies.
ALTER TABLE audit ALTER COLUMN details SET STATISTICS 0;
ALTER TABLE outbox ALTER COLUMN payload SET STATISTICS 0;
ALTER TABLE workflow_commands ALTER COLUMN payload SET STATISTICS 0;
ALTER TABLE workflow_stream_entities ALTER COLUMN payload SET STATISTICS 0;
ALTER TABLE spring_session_attributes ALTER COLUMN attribute_bytes SET STATISTICS 0;
ALTER TABLE oauth2_authorization ALTER COLUMN attributes SET STATISTICS 0;
ALTER TABLE oauth2_authorization ALTER COLUMN authorization_code_metadata SET STATISTICS 0;
ALTER TABLE oauth2_authorization ALTER COLUMN access_token_metadata SET STATISTICS 0;
ALTER TABLE oauth2_authorization ALTER COLUMN oidc_id_token_metadata SET STATISTICS 0;
ALTER TABLE oauth2_authorization ALTER COLUMN refresh_token_metadata SET STATISTICS 0;
ALTER TABLE oauth2_authorization ALTER COLUMN user_code_metadata SET STATISTICS 0;
ALTER TABLE oauth2_authorization ALTER COLUMN device_code_metadata SET STATISTICS 0;
ALTER TABLE oauth2_registered_client ALTER COLUMN client_settings SET STATISTICS 0;
ALTER TABLE oauth2_registered_client ALTER COLUMN token_settings SET STATISTICS 0;
ALTER TABLE assets ALTER COLUMN parameters SET STATISTICS 0;
ALTER TABLE topology_versions ALTER COLUMN nodes SET STATISTICS 0;
ALTER TABLE topology_versions ALTER COLUMN edges SET STATISTICS 0;
ALTER TABLE shifts ALTER COLUMN snapshot SET STATISTICS 0;
ALTER TABLE switching_programs ALTER COLUMN steps SET STATISTICS 0;
ALTER TABLE planned_outages ALTER COLUMN asset_ids SET STATISTICS 0;
ALTER TABLE failed_messages ALTER COLUMN payload_base64 SET STATISTICS 0;
