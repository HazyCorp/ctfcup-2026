-- Index every user-referencing FK column so deleting orphaned users stays
-- indexed (the org-scoped tables are already emptied per-org, but the FK check
-- still scans each table per deleted row unless the column is indexed).
CREATE INDEX IF NOT EXISTS audit_actor_id_idx
  ON audit (actor_id) WHERE actor_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS incidents_author_id_idx
  ON incidents (author_id) WHERE author_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS incidents_responsible_id_idx
  ON incidents (responsible_id) WHERE responsible_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS files_created_by_idx
  ON files (created_by) WHERE created_by IS NOT NULL;
CREATE INDEX IF NOT EXISTS shifts_incoming_user_id_idx
  ON shifts (incoming_user_id) WHERE incoming_user_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS shifts_outgoing_user_id_idx
  ON shifts (outgoing_user_id) WHERE outgoing_user_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS portal_oidc_clients_created_by_idx
  ON portal_oidc_clients (created_by) WHERE created_by IS NOT NULL;
CREATE INDEX IF NOT EXISTS workflow_commands_actor_id_idx
  ON workflow_commands (actor_id) WHERE actor_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS failed_messages_replayed_by_idx
  ON failed_messages (replayed_by) WHERE replayed_by IS NOT NULL;
CREATE INDEX IF NOT EXISTS account_security_events_user_id_idx
  ON account_security_events (user_id);

-- Re-declare the prune with orphaned-user cleanup appended. Orphaned = no
-- memberships anywhere. account_security_events is deleted first; the users
-- DELETE is guarded against the two cross-org references that can survive the
-- org-scoped pass (audit.actor_id, failed_messages.replayed_by) and wrapped so a
-- stray reference can't fail the whole cycle.
CREATE OR REPLACE FUNCTION public.portal_prune_expired_state() RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, public, pg_temp AS $$
DECLARE cutoff timestamptz := now() - interval '30 minutes';
BEGIN
  -- operational logs with their own retention
  DELETE FROM login_attempts WHERE attempted_at < now() - interval '1 day';
  DELETE FROM password_reset_codes WHERE expires_at < now() - interval '1 day';
  DELETE FROM spring_session WHERE expiry_time < (extract(epoch FROM now()) * 1000)::bigint;
  DELETE FROM failed_messages WHERE replay_available_at IS NULL
    AND coalesce(replayed_at,last_failed_at,created_at) < now() - interval '30 days';
  DELETE FROM simulator_incident_packets p WHERE p.created_at < now() - interval '38 days'
    AND NOT EXISTS (SELECT 1 FROM failed_messages f WHERE f.replay_available_at IS NOT NULL
      AND f.replay_payload ? 'incident' AND f.replay_payload->>'event_id'=p.event_id::text);
  DELETE FROM audit_deliveries WHERE delivered_at IS NOT NULL AND delivered_at < now() - interval '1 hour';
  DELETE FROM outbox WHERE delivered_at IS NOT NULL AND delivered_at < now() - interval '1 hour';
  DELETE FROM audit WHERE created_at < now() - interval '1 day';

  -- Keep the last 30 rounds (~30 min) of flagstore state; delete older org-scoped rows.
  DROP TABLE IF EXISTS _old_orgs;
  CREATE TEMP TABLE _old_orgs AS
    SELECT id FROM organizations WHERE created_at < cutoff ORDER BY created_at ASC LIMIT 2000;

  -- org-scoped children, leaf-first
  DELETE FROM workorder_assets         WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM workorders               WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM incidents                WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM shifts                   WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM files                    WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM switching_programs       WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM planned_outages          WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM asset_reservations       WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM telemetry_aggregates     WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM telemetry_current        WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM telemetry_history        WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM assets                   WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM telemetry_sources        WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM portal_oidc_clients      WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM workflow_history         WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM workflow_stream_entities WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM workflow_commands        WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM topology_versions        WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM audit_deliveries         WHERE id IN (SELECT id FROM audit WHERE organization_id IN (SELECT id FROM _old_orgs));
  DELETE FROM audit                    WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM outbox                   WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM failed_messages          WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM password_reset_codes     WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM memberships              WHERE organization_id IN (SELECT id FROM _old_orgs); -- cascades membership_roles + membership_districts

  -- scaffolding
  DELETE FROM districts     WHERE organization_id IN (SELECT id FROM _old_orgs);
  DELETE FROM organizations WHERE id IN (SELECT id FROM _old_orgs);

  -- orphaned users (owner_recovery_codes + portal_http_sessions cascade)
  DELETE FROM account_security_events WHERE user_id IN (
    SELECT u.id FROM users u WHERE NOT EXISTS (SELECT 1 FROM memberships m WHERE m.user_id = u.id));
  BEGIN
    DELETE FROM users u
      WHERE NOT EXISTS (SELECT 1 FROM memberships m WHERE m.user_id = u.id)
        AND NOT EXISTS (SELECT 1 FROM audit a WHERE a.actor_id = u.id)
        AND NOT EXISTS (SELECT 1 FROM failed_messages f WHERE f.replayed_by = u.id);
  EXCEPTION WHEN foreign_key_violation THEN
    NULL; -- a few cross-org references remain; retried next cycle
  END;

  DROP TABLE _old_orgs;
END;
$$;
