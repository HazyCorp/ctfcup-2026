-- Replace the created_at-based prune with an org-scoped one. Deletion by
-- organization_id keeps the composite (organization_id, id) FKs consistent and
-- prunes every org-scoped child (including the tables 054 missed), so districts
-- and organizations can then be deleted without FK violations.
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

  DROP TABLE _old_orgs;
END;
$$;
