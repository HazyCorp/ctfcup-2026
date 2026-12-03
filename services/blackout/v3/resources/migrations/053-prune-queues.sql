-- Prune delivered delivery/outbox rows and old audit events so the queue and
-- projection tables do not grow unbounded under sustained load.
CREATE OR REPLACE FUNCTION public.portal_prune_expired_state() RETURNS void
LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
  DELETE FROM public.login_attempts WHERE attempted_at < now() - interval '1 day';
  DELETE FROM public.password_reset_codes WHERE expires_at < now() - interval '1 day';
  DELETE FROM public.spring_session WHERE expiry_time < (extract(epoch FROM now()) * 1000)::bigint;
  DELETE FROM public.failed_messages WHERE replay_available_at IS NULL
    AND coalesce(replayed_at,last_failed_at,created_at) < now() - interval '30 days';
  DELETE FROM public.simulator_incident_packets p WHERE p.created_at < now() - interval '38 days'
    AND NOT EXISTS (SELECT 1 FROM public.failed_messages f WHERE f.replay_available_at IS NOT NULL
      AND f.replay_payload ? 'incident' AND f.replay_payload->>'event_id'=p.event_id::text);
  DELETE FROM public.audit_deliveries WHERE delivered_at IS NOT NULL
    AND delivered_at < now() - interval '1 hour';
  DELETE FROM public.outbox WHERE delivered_at IS NOT NULL
    AND delivered_at < now() - interval '1 hour';
  DELETE FROM public.audit WHERE created_at < now() - interval '1 day';
$$;
