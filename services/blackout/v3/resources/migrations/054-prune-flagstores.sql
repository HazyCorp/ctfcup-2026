CREATE OR REPLACE FUNCTION public.portal_prune_expired_state() RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, public, pg_temp AS $$
DECLARE cutoff timestamptz := now() - interval '30 minutes';
BEGIN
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

  DELETE FROM workorder_assets wa USING workorders w
    WHERE wa.workorder_id = w.id AND wa.organization_id = w.organization_id AND w.created_at < cutoff;
  DELETE FROM workorders WHERE created_at < cutoff;
  DELETE FROM incidents WHERE created_at < cutoff;
  DELETE FROM shift_snapshot_items ssi USING shifts s
    WHERE ssi.shift_id = s.id AND s.created_at < cutoff;
  DELETE FROM shifts WHERE created_at < cutoff;
  DELETE FROM files WHERE created_at < cutoff;
  DELETE FROM switching_programs WHERE created_at < cutoff;
  DELETE FROM planned_outages WHERE created_at < cutoff;
  DELETE FROM asset_reservations ar USING assets a
    WHERE ar.asset_id = a.id AND ar.organization_id = a.organization_id AND a.created_at < cutoff;
  DELETE FROM telemetry_aggregates ta USING assets a
    WHERE ta.asset_id = a.id AND ta.organization_id = a.organization_id AND a.created_at < cutoff;
  DELETE FROM telemetry_current tc USING assets a
    WHERE tc.asset_id = a.id AND tc.organization_id = a.organization_id AND a.created_at < cutoff;
  DELETE FROM telemetry_history th USING assets a
    WHERE th.asset_id = a.id AND th.organization_id = a.organization_id AND a.created_at < cutoff;
  DELETE FROM assets a WHERE a.created_at < cutoff AND NOT EXISTS (SELECT 1 FROM incidents i WHERE i.asset_id = a.id);
  DELETE FROM telemetry_sources WHERE organization_id IN (SELECT id FROM organizations WHERE created_at < cutoff);
  DELETE FROM portal_oidc_clients WHERE created_at < cutoff;

  DELETE FROM memberships WHERE created_at < cutoff;
  DELETE FROM districts d WHERE d.created_at < cutoff
    AND NOT EXISTS (SELECT 1 FROM assets a WHERE a.district_id = d.id)
    AND NOT EXISTS (SELECT 1 FROM incidents i WHERE i.district_id = d.id)
    AND NOT EXISTS (SELECT 1 FROM membership_districts md WHERE md.district_id = d.id)
    AND NOT EXISTS (SELECT 1 FROM telemetry_sources ts WHERE ts.district_id = d.id);
  DELETE FROM organizations o WHERE o.created_at < cutoff
    AND NOT EXISTS (SELECT 1 FROM districts d WHERE d.organization_id = o.id)
    AND NOT EXISTS (SELECT 1 FROM memberships m WHERE m.organization_id = o.id);
  DELETE FROM account_security_events ase USING users u
    WHERE ase.user_id = u.id AND u.created_at < cutoff
    AND NOT EXISTS (SELECT 1 FROM memberships m WHERE m.user_id = u.id);
  DELETE FROM owner_recovery_codes orc USING users u
    WHERE orc.user_id = u.id AND u.created_at < cutoff
    AND NOT EXISTS (SELECT 1 FROM memberships m WHERE m.user_id = u.id);
  DELETE FROM users u WHERE u.created_at < cutoff
    AND NOT EXISTS (SELECT 1 FROM memberships m WHERE m.user_id = u.id);
END;
$$;
