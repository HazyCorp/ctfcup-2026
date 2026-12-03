-- Sessions are the one piece of state the org-scoped prune cannot reach:
-- spring_session has no FK back to users (principal_name is a plain text uuid),
-- so a pruned user leaves its session, attributes and the HTTP-session
-- projection behind until expiry_time finally passes. Prune them in bounded
-- batches by expiry_time first (Spring Session semantics), then any session
-- whose principal_name no longer resolves to a user, ordered by last_access_time.
CREATE INDEX IF NOT EXISTS users_id_text_idx
  ON users ((id::text));

CREATE OR REPLACE FUNCTION public.portal_prune_expired_sessions(p_batch integer DEFAULT 5000)
RETURNS bigint
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, public, pg_temp AS $$
DECLARE
  now_ms bigint := (extract(epoch FROM clock_timestamp()) * 1000)::bigint;
  deleted bigint := 0;
  n bigint;
BEGIN
  -- Expired sessions. spring_session_attributes and portal_http_sessions both
  -- reference spring_session, so delete the children first, then the session.
  WITH doomed AS (
    SELECT primary_id FROM spring_session
    WHERE expiry_time < now_ms
    ORDER BY expiry_time ASC
    LIMIT p_batch
  ),
  a AS (
    DELETE FROM spring_session_attributes
    WHERE session_primary_id IN (SELECT primary_id FROM doomed)
  ),
  h AS (
    DELETE FROM portal_http_sessions
    WHERE primary_id IN (SELECT primary_id FROM doomed)
  )
  DELETE FROM spring_session
  WHERE primary_id IN (SELECT primary_id FROM doomed);
  GET DIAGNOSTICS n = ROW_COUNT;
  deleted := deleted + n;

  -- Orphaned sessions: the owning user has already been pruned, so the session
  -- can never authenticate again even though its expiry_time is still in the
  -- future. Use last_access_time so only long-idle orphans are removed.
  IF n < p_batch THEN
    WITH doomed AS (
      SELECT s.primary_id
      FROM spring_session s
      WHERE s.principal_name IS NOT NULL
        AND s.last_access_time < now_ms
        AND NOT EXISTS (SELECT 1 FROM users u WHERE u.id::text = s.principal_name)
      LIMIT p_batch - n
    ),
    a AS (
      DELETE FROM spring_session_attributes
      WHERE session_primary_id IN (SELECT primary_id FROM doomed)
    ),
    h AS (
      DELETE FROM portal_http_sessions
      WHERE primary_id IN (SELECT primary_id FROM doomed)
    )
    DELETE FROM spring_session
    WHERE primary_id IN (SELECT primary_id FROM doomed);
    GET DIAGNOSTICS n = ROW_COUNT;
    deleted := deleted + n;
  END IF;

  RETURN deleted;
END;
$$;
REVOKE ALL ON FUNCTION public.portal_prune_expired_sessions(integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.portal_prune_expired_sessions(integer) TO portal;

-- Re-declare the prune with bounded session batches replacing the single
-- unbounded spring_session DELETE. Everything else (mailbox retention,
-- org-scoped deletion, orphaned users) is unchanged from 058.
CREATE OR REPLACE FUNCTION public.portal_prune_expired_state() RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, public, pg_temp AS $$
DECLARE cutoff timestamptz := now() - interval '30 minutes';
BEGIN
  -- operational logs with their own retention
  DELETE FROM login_attempts WHERE attempted_at < now() - interval '1 day';
  DELETE FROM password_reset_codes WHERE expires_at < now() - interval '1 day';

  -- bounded session batches (expired, then orphaned)
  PERFORM portal_prune_expired_sessions(5000);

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
  -- Capture the users of those orgs before their memberships are deleted.
  CREATE TEMP TABLE _old_users AS
    SELECT DISTINCT user_id FROM memberships WHERE organization_id IN (SELECT id FROM _old_orgs);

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
  DELETE FROM account_security_events WHERE user_id IN (SELECT user_id FROM _old_users);
  BEGIN
    DELETE FROM users u
      WHERE u.id IN (SELECT user_id FROM _old_users)
        AND NOT EXISTS (SELECT 1 FROM memberships m WHERE m.user_id = u.id)
        AND NOT EXISTS (SELECT 1 FROM audit a WHERE a.actor_id = u.id)
        AND NOT EXISTS (SELECT 1 FROM failed_messages f WHERE f.replayed_by = u.id);
  EXCEPTION WHEN foreign_key_violation THEN
    NULL; -- a few cross-org references remain; retried next cycle
  END;

  DROP TABLE _old_users;
  DROP TABLE _old_orgs;
END;
$$;
