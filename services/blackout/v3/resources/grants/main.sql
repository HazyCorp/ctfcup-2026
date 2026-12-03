GRANT USAGE ON SCHEMA public TO portal_api, portal_worker, portal_outbox, portal_ingest, portal_simulator;

GRANT SELECT, INSERT, UPDATE, DELETE ON users, organizations, districts, memberships, membership_roles,
  membership_districts, spring_session, spring_session_attributes, portal_http_sessions, login_attempts,
  password_reset_codes, portal_oidc_clients, oauth2_registered_client, oauth2_authorization,
  oauth2_authorization_consent TO portal_api;
REVOKE ALL ON owner_recovery_codes FROM portal_api;
GRANT INSERT ON account_security_events TO portal_api;
GRANT SELECT, INSERT, UPDATE ON assets, incidents, workorders, switching_programs, planned_outages,
  shifts, topology_versions, files, workflow_commands, asset_reservations TO portal_api;
GRANT SELECT, INSERT(fingerprint) ON attachment_key_identity TO portal_api;
GRANT SELECT, INSERT ON shift_snapshot_items, workorder_assets, workflow_stream_entities, telemetry_sources, audit,
  audit_deliveries, outbox TO portal_api;
REVOKE UPDATE(replayed_at) ON failed_messages FROM portal_api;
GRANT SELECT, UPDATE(replayed_by, replay_payload, replay_available_at) ON failed_messages TO portal_api;
GRANT SELECT ON workflow_history, workflow_stream_workers, simulator_incident_packets, telemetry_current,
  schema_migrations, bootstrap_state TO portal_api;
GRANT EXECUTE ON FUNCTION capture_shift_snapshot(uuid,uuid,uuid),
  shift_snapshot_page(uuid,uuid,uuid,uuid,text,bigint,integer),
  portal_domain_fail(integer,text,text),
  portal_submit_workorder(uuid,uuid,uuid,uuid,integer,jsonb,text,uuid,uuid,text),
  portal_audit_event(uuid,uuid,uuid,uuid,text,uuid,text,jsonb,text) TO portal_api;

GRANT SELECT, UPDATE(status, pending_command, version, updated_at, report_file_id, report_comment,
  closure_comment) ON workorders TO portal_worker;
GRANT SELECT, UPDATE(status, current_step, pending_command, version, updated_at) ON portal_switching_projection TO portal_worker;
GRANT SELECT, UPDATE(status, pending_command, version, updated_at) ON planned_outages TO portal_worker;
GRANT SELECT, UPDATE(status, applied_at) ON workflow_commands TO portal_worker;
GRANT SELECT, UPDATE(active) ON asset_reservations TO portal_worker;
GRANT SELECT ON workorder_assets TO portal_worker;
GRANT SELECT(id, type), UPDATE(updated_at) ON assets TO portal_worker;
GRANT SELECT(id, status, pending_command) ON portal_switching_projection TO portal_api;
GRANT EXECUTE ON FUNCTION portal_equipment_execution_conflict(uuid,text,uuid,text,boolean) TO portal_api, portal_worker;
GRANT SELECT(id, organization_id, status, version), UPDATE(status, version, updated_at) ON incidents TO portal_worker;
GRANT SELECT, INSERT ON workflow_history TO portal_worker;
GRANT SELECT, UPDATE(terminal, reminder_sequence, next_reminder_at) ON workflow_stream_entities TO portal_worker;
GRANT SELECT, INSERT, UPDATE, DELETE ON workflow_stream_workers TO portal_worker;
GRANT SELECT, UPDATE(delivered_at, attempts, last_error_code, available_at) ON outbox TO portal_worker, portal_outbox;

GRANT SELECT, UPDATE(claim_token, attempts, available_at, delivered_at, last_error_code) ON audit_deliveries TO portal_outbox;
GRANT SELECT(id, organization_id, district_id, entity_type, entity_id, action) ON audit TO portal_outbox;
GRANT EXECUTE ON FUNCTION portal_claim_audit(uuid) TO portal_outbox;

GRANT INSERT, SELECT(id) ON audit TO portal_worker, portal_ingest;
GRANT INSERT ON audit_deliveries TO portal_worker, portal_ingest;
GRANT SELECT(id, organization_id, district_id) ON assets TO portal_ingest;
GRANT SELECT(id, organization_id) ON districts TO portal_ingest;
GRANT SELECT(organization_id, district_id, source_id, enabled) ON telemetry_sources TO portal_ingest;
GRANT SELECT(event_id, packet_hash) ON simulator_incident_packets TO portal_ingest;
GRANT INSERT(id, organization_id, district_id, asset_id, title, description, priority, author_id, source_event_id),
  SELECT(id, source_event_id) ON incidents TO portal_ingest;
GRANT SELECT, INSERT, UPDATE ON telemetry_current TO portal_ingest;
GRANT SELECT, INSERT, DELETE ON processed_events TO portal_ingest;
GRANT INSERT, SELECT(id, subject, replay_payload, replay_available_at, deliveries),
  UPDATE(replay_available_at, replayed_at, last_failed_at, error_code, deliveries) ON failed_messages TO portal_ingest;
GRANT SELECT(id, object_key, status, updated_at, object_cleaned_at), UPDATE(status, upload_attempt, object_cleaned_at, updated_at)
  ON files TO portal_ingest;
GRANT SELECT, UPDATE, DELETE ON file_object_tombstones TO portal_ingest;
GRANT EXECUTE ON FUNCTION portal_prune_expired_state(),
  portal_record_ingest_failure(uuid,uuid,bytea,timestamptz,uuid,uuid,text,text,integer) TO portal_ingest;

GRANT SELECT(id, organization_id, district_id, type, designation) ON assets TO portal_simulator;
GRANT SELECT(organization_id, district_id, source_id, enabled, epoch, last_sequence),
  UPDATE(last_sequence, updated_at) ON telemetry_sources TO portal_simulator;
GRANT INSERT(event_id, packet_hash) ON simulator_incident_packets TO portal_simulator;
